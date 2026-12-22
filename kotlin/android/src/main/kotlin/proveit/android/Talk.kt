package proveit.android

import android.Manifest.permission.RECORD_AUDIO
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import proveit.CallNote
import proveit.Relay
import proveit.ServerError
import proveit.Sound

/** WebRTC, the microphone and the speaker on Android. The counterpart of Microphone.kt on Linux. */
class Talk(private val app: App) : Sound {
    private var module: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var source: AudioSource? = null
    private var track: AudioTrack? = null
    private val lines = CopyOnWriteArrayList<Wire>()
    private val audio = app.getSystemService(AudioManager::class.java)

    override fun start() {
        if (app.model.activity?.askAndWait(RECORD_AUDIO) != true) throw ServerError(400, "allow the microphone in settings")
        try {
            // Only with this may the microphone stay on while the phone is locked.
            ContextCompat.startForegroundService(app, Intent(app, TalkService::class.java))
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            loud()
            val m = JavaAudioDeviceModule.builder(app).createAudioDeviceModule().also { module = it }
            val f = PeerConnectionFactory.builder().setAudioDeviceModule(m).createPeerConnectionFactory().also { factory = it }
            track = f.createAudioTrack("voice", f.createAudioSource(MediaConstraints()).also { source = it })
        } catch (e: Throwable) { // also a library that does not load on this phone
            System.err.println("voice: $e")
            stop()
            throw ServerError(400, "no sound on this phone")
        }
    }

    /** Headphones if there are any, else the speaker: the phone stands on the desk. */
    private fun loud() {
        if (Build.VERSION.SDK_INT >= 31) {
            val all = audio.availableCommunicationDevices
            val ears = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
            (all.firstOrNull { it.type in ears } ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER })?.let(audio::setCommunicationDevice)
        } else @Suppress("DEPRECATION") {
            val ears = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            audio.isSpeakerphoneOn = !ears
        }
    }

    override fun mute(on: Boolean) { track?.setEnabled(!on) }

    override fun stop() {
        lines.forEach { it.close() }
        runCatching { track?.dispose() }; track = null
        runCatching { source?.dispose() }; source = null
        runCatching { factory?.dispose() }; factory = null
        runCatching { module?.release() }; module = null
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else @Suppress("DEPRECATION") { audio.isSpeakerphoneOn = false }
        audio.mode = AudioManager.MODE_NORMAL
        TalkService.stop(app)
    }

    override fun open(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Sound.Event) -> Unit): Sound.Line = Wire(relay, found, event).also { lines += it }

    private inner class Wire(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Sound.Event) -> Unit) : Sound.Line {
        private var connection: PeerConnection? = null

        init {
            val servers = listOfNotNull(relay?.let { PeerConnection.IceServer.builder(it.urls).setUsername(it.username).setPassword(it.password).createIceServer() })
            val c = PeerConnection.RTCConfiguration(servers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY // finds its way again when the network changes
                turnPortPrunePolicy = PeerConnection.PortPrunePolicy.PRUNE_BASED_ON_PRIORITY
            }
            connection = factory!!.createPeerConnection(c, object : PeerConnection.Observer {
                override fun onIceCandidate(c: IceCandidate) = found(CallNote.Candidate(c.sdp, c.sdpMid, c.sdpMLineIndex))
                override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
                    when (state) {
                        PeerConnection.PeerConnectionState.CONNECTED -> event(Sound.Event.CONNECTED)
                        PeerConnection.PeerConnectionState.DISCONNECTED -> event(Sound.Event.LOST)
                        PeerConnection.PeerConnectionState.FAILED -> event(Sound.Event.FAILED)
                        else -> {}
                    }
                }
                override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
                override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
                override fun onIceConnectionReceivingChange(on: Boolean) {}
                override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
                override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
                override fun onAddStream(s: MediaStream?) {}
                override fun onRemoveStream(s: MediaStream?) {}
                override fun onDataChannel(c: DataChannel?) {}
                override fun onRenegotiationNeeded() {}
            })?.also { it.addTrack(track!!, listOf("voice")) }
        }

        // The library calls back when it is done. This waits for it, like receiving from a channel.
        private fun <T> wait(ask: (PeerConnection, CompletableFuture<T?>) -> Unit): T? {
            val c = synchronized(this) { connection } ?: return null
            return runCatching { CompletableFuture<T?>().also { ask(c, it) }.get(10, TimeUnit.SECONDS) }.getOrNull()
        }
        private fun done(f: CompletableFuture<Boolean?>) = object : Told() { override fun onSetSuccess() { f.complete(true) }; override fun onSetFailure(error: String?) { f.complete(null) } }
        private fun made(f: CompletableFuture<SessionDescription?>) = object : Told() { override fun onCreateSuccess(d: SessionDescription) { f.complete(d) }; override fun onCreateFailure(error: String?) { f.complete(null) } }

        private fun take(type: SessionDescription.Type, sdp: String) = wait<Boolean> { c, f -> c.setRemoteDescription(done(f), SessionDescription(type, sdp)) } == true
        private fun describe(d: SessionDescription?): String? = d?.takeIf { wait<Boolean> { c, f -> c.setLocalDescription(done(f), d) } == true }?.description

        override fun offer() = describe(wait { c, f -> c.createOffer(made(f), MediaConstraints()) })
        override fun answer(sdp: String) = if (take(SessionDescription.Type.OFFER, sdp)) describe(wait { c, f -> c.createAnswer(made(f), MediaConstraints()) }) else null
        override fun accept(sdp: String) = take(SessionDescription.Type.ANSWER, sdp)
        override fun add(candidates: List<CallNote.Candidate>) {
            // One that does not work is not worth a word: there are others.
            for (c in candidates) runCatching { synchronized(this) { connection }?.addIceCandidate(IceCandidate(c.mid, c.line, c.sdp)) }
        }
        override fun close() {
            lines -= this
            synchronized(this) { connection.also { connection = null } }?.let { runCatching { it.dispose() } }
        }
    }
}

/** What WebRTC says when something is done. Each use needs only two of these. */
private open class Told : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String?) {}
    override fun onSetFailure(error: String?) {}
}

/** Keeps the microphone open while somebody talks and the phone is locked. It has no work of its own. */
class TalkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val model = (application as App).model
        if (intent == null || !model.people.voice.isOn) { // hung up before this began, or left over from a process that is gone
            runCatching { front(model) }
            end(); return START_NOT_STICKY
        }
        running = true
        runCatching { front(model) }.onFailure { System.err.println("voice service: $it"); end() }
        return START_NOT_STICKY
    }
    private fun front(model: Model) = ServiceCompat.startForeground(this, Notices.RUNNING, notice(model), if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
    private fun end() { running = false; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { running = false; (application as App).model.changed(); super.onDestroy() }

    companion object {
        @Volatile var running = false; private set
        private fun notice(model: Model) = Notices.running(model.app, model.current, model.current?.let(model::tagName), System.currentTimeMillis())
        fun refresh(app: App) = app.getSystemService(android.app.NotificationManager::class.java).notify(Notices.RUNNING, notice(app.model))
        /** If it is only just starting, it sees by itself that nobody talks any more. Stopping it then would crash the app. */
        fun stop(app: Context) { if (running) app.stopService(Intent(app, TalkService::class.java)) }
    }
}
