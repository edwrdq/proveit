package proveit.desktop

import proveit.ui.*
import dev.onvoid.webrtc.*
import dev.onvoid.webrtc.media.MediaStreamTrack
import dev.onvoid.webrtc.media.audio.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import proveit.CallNote
import proveit.Relay
import proveit.ServerError
import proveit.Sound

/** WebRTC on Linux and Windows. [devices] and [source] can be replaced in tests, which have no microphone. */
class Microphone(
    private val devices: () -> AudioDeviceModuleBase = ::AudioDeviceModule,
    private val source: ((PeerConnectionFactory) -> AudioTrackSource)? = null,
    private val heard: ((MediaStreamTrack) -> Unit)? = null,
) : Sound {
    private var module: AudioDeviceModuleBase? = null
    private var factory: PeerConnectionFactory? = null
    private var track: AudioTrack? = null
    private val lines = CopyOnWriteArrayList<Wire>()

    override fun start() {
        try {
            val m = devices().also { module = it }
            val f = PeerConnectionFactory(m).also { factory = it }
            // Speakers and microphone of a laptop are close together: without this, everybody hears themselves.
            val options = AudioOptions().apply { echoCancellation = true; autoGainControl = true; noiseSuppression = true; highpassFilter = true }
            track = f.createAudioTrack("voice", source?.invoke(f) ?: f.createAudioSource(options))
        } catch (e: Throwable) { // also a library that does not load on this computer
            System.err.println("voice: $e")
            stop()
            throw ServerError(400, "no sound on this computer")
        }
    }

    override fun mute(on: Boolean) { track?.setEnabled(!on) }

    override fun stop() {
        lines.forEach { it.close() }
        runCatching { track?.dispose() }; track = null
        runCatching { factory?.dispose() }; factory = null
        runCatching { module?.dispose() }; module = null
    }

    override fun open(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Sound.Event) -> Unit): Sound.Line = Wire(relay, found, event).also { lines += it }

    private inner class Wire(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Sound.Event) -> Unit) : Sound.Line {
        private var connection: RTCPeerConnection? = null

        init {
            val c = RTCConfiguration().apply {
                bundlePolicy = RTCBundlePolicy.MAX_BUNDLE
                continualGatheringPolicy = RTCContinualGatheringPolicy.GATHER_CONTINUALLY // finds its way again when the network changes
                turnPortPrunePolicy = RTCPortPrunePolicy.PRUNE_BASED_ON_PRIORITY
                if (relay != null) iceServers.add(RTCIceServer().apply { urls = relay.urls; username = relay.username; password = relay.password })
            }
            connection = factory!!.createPeerConnection(c, object : PeerConnectionObserver {
                override fun onIceCandidate(c: RTCIceCandidate) = found(CallNote.Candidate(c.sdp, c.sdpMid, c.sdpMLineIndex))
                override fun onConnectionChange(state: RTCPeerConnectionState) {
                    when (state) {
                        RTCPeerConnectionState.CONNECTED -> event(Sound.Event.CONNECTED)
                        RTCPeerConnectionState.DISCONNECTED -> event(Sound.Event.LOST)
                        RTCPeerConnectionState.FAILED -> event(Sound.Event.FAILED)
                        else -> {}
                    }
                }
                override fun onTrack(t: RTCRtpTransceiver) { heard?.invoke(t.receiver.track) }
            }).also { it.addTrack(track!!, listOf("voice")) }
        }

        // The library calls back when it is done. This waits for it, like receiving from a channel.
        private fun <T> wait(ask: (RTCPeerConnection, CompletableFuture<T?>) -> Unit): T? {
            val c = synchronized(this) { connection } ?: return null
            return runCatching { CompletableFuture<T?>().also { ask(c, it) }.get(10, TimeUnit.SECONDS) }.getOrNull()
        }
        private fun done(f: CompletableFuture<Boolean?>) = object : SetSessionDescriptionObserver { override fun onSuccess() { f.complete(true) }; override fun onFailure(error: String?) { f.complete(null) } }
        private fun made(f: CompletableFuture<RTCSessionDescription?>) = object : CreateSessionDescriptionObserver { override fun onSuccess(d: RTCSessionDescription) { f.complete(d) }; override fun onFailure(error: String?) { f.complete(null) } }

        private fun take(type: RTCSdpType, sdp: String) = wait<Boolean> { c, f -> c.setRemoteDescription(RTCSessionDescription(type, sdp), done(f)) } == true
        private fun describe(d: RTCSessionDescription?): String? = d?.takeIf { wait<Boolean> { c, f -> c.setLocalDescription(d, done(f)) } == true }?.sdp

        override fun offer() = describe(wait { c, f -> c.createOffer(RTCOfferOptions(), made(f)) })
        override fun answer(sdp: String) = if (take(RTCSdpType.OFFER, sdp)) describe(wait { c, f -> c.createAnswer(RTCAnswerOptions(), made(f)) }) else null
        override fun accept(sdp: String) = take(RTCSdpType.ANSWER, sdp)
        override fun add(candidates: List<CallNote.Candidate>) {
            // One that does not work is not worth a word: there are others.
            for (c in candidates) runCatching { synchronized(this) { connection }?.addIceCandidate(RTCIceCandidate(c.mid, c.line, c.sdp)) }
        }
        override fun close() {
            lines -= this
            synchronized(this) { connection.also { connection = null } }?.let { runCatching { it.close() } }
        }
    }
}
