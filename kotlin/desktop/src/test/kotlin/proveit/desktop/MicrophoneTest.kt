package proveit.desktop

import proveit.ui.*
import dev.onvoid.webrtc.media.audio.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.*
import proveit.CallNote
import proveit.Sound

/** Two connections in one program, with a made-up tone instead of a microphone and nothing played. */
class MicrophoneTest {
    private class End {
        val tone = CustomAudioSource(); val loudest = AtomicInteger()
        val found = CopyOnWriteArrayList<CallNote.Candidate>(); val events = CopyOnWriteArrayList<Sound.Event>()
        val mic = Microphone(::HeadlessAudioDeviceModule, { tone }) { t ->
            (t as AudioTrack).addSink { data, _, _, _, _ ->
                var top = 0
                for (i in 0 until data.size - 1 step 2) top = maxOf(top, kotlin.math.abs((data[i].toInt() and 255) or (data[i + 1].toInt() shl 8)))
                loudest.set(top)
            }
        }
        fun open() = mic.open(null, found::add, events::add)
    }
    private fun until(what: String, seconds: Int = 15, ok: () -> Boolean) { val end = System.nanoTime() + seconds * 1_000_000_000L; while (!ok()) { if (System.nanoTime() > end) fail(what); Thread.sleep(20) } }

    @Test fun soundGoesFromOneToTheOther() {
        val a = End(); val b = End()
        a.mic.start(); b.mic.start()
        var on = true
        val player = thread {
            var n = 0
            while (on) {
                val bytes = ByteArray(960)
                for (i in 0 until 480) { val v = (sin(2 * PI * 440 * n++ / 48000) * 12000).toInt(); bytes[2 * i] = v.toByte(); bytes[2 * i + 1] = (v shr 8).toByte() }
                a.tone.pushAudio(bytes, 16, 48000, 1, 480)
                Thread.sleep(10)
            }
        }
        try {
            val x = a.open(); val y = b.open()
            val answer = y.answer(assertNotNull(x.offer()))
            assertTrue(x.accept(assertNotNull(answer)))
            var i = 0; var j = 0
            until("connected") {
                while (i < a.found.size) y.add(listOf(a.found[i++])); while (j < b.found.size) x.add(listOf(b.found[j++]))
                Sound.Event.CONNECTED in a.events && Sound.Event.CONNECTED in b.events
            }
            until("heard") { b.loudest.get() > 3000 }
            a.mic.mute(true); until("silent") { b.loudest.get() < 50 }
            a.mic.mute(false); until("heard again") { b.loudest.get() > 3000 }
        } finally { on = false; player.join(); a.mic.stop(); b.mic.stop() }
        a.mic.start(); a.mic.stop() // and once more
    }
}
