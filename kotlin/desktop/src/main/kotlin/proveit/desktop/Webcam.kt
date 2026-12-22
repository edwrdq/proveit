package proveit.desktop

import proveit.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.File
import java.io.InputStream
import org.jetbrains.skia.Image

/** Pulls single JPEG pictures out of a stream of them. Stops at its end, or when [each] says false. */
internal fun jpegs(from: InputStream, each: (ByteArray) -> Boolean) {
    val input = from.buffered(1 shl 16); val picture = java.io.ByteArrayOutputStream(1 shl 17)
    var before = -1; var inside = false
    while (true) {
        val b = input.read()
        if (b < 0) return
        // A JPEG starts with FF D8 and ends with FF D9.
        if (!inside && before == 0xFF && b == 0xD8) { inside = true; picture.reset(); picture.write(0xFF) }
        if (inside) picture.write(b)
        if (inside && before == 0xFF && b == 0xD9) { inside = false; if (!each(picture.toByteArray())) return }
        before = b
    }
}

/** Something that can be filmed: the webcam or the screen. */
interface Eye {
    /** Programs that write JPEG pictures to their output, to try in turn. null: refused, so stop trying. [again]: they stopped by themselves. */
    fun open(again: Boolean): List<List<String>>?
    fun close() {}
}

/** The webcam, read through ffmpeg. */
class Webcam(private val inputs: () -> List<List<String>> = ::cameras) : Eye {
    override fun open(again: Boolean) = inputs().map {
        listOf("ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin") + it + listOf("-vf", "fps=10", "-c:v", "mjpeg", "-q:v", "4", "-pix_fmt", "yuvj420p", "-f", "mjpeg", "-")
    }

    companion object {
        private fun cameras(): List<List<String>> {
            // Any ffmpeg input can stand in for the camera, so tests need no real one.
            System.getenv("PROVEIT_CAMERA")?.let { return listOf(it.split(" ")) }
            // One camera has several entries, and only some give pictures. The first that does is used.
            return File("/dev").list().orEmpty().filter { it.matches(Regex("video\\d+")) }.sortedBy { it.drop(5).toInt() }
                .map { listOf("-f", "v4l2", "-video_size", "1280x720", "-i", "/dev/$it") }
        }
    }
}

/**
 * Looks through an [Eye]. It is only open, and the webcam's light on, between
 * [on] and [off]. If nothing comes, because another app has the webcam, this
 * keeps trying. [refused] is called when somebody said no.
 */
class Lens(private val eye: Eye, private val refused: () -> Unit = {}) {
    /** What it sees now, for the start screen. null while there is nothing. */
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set

    private class Shot(val jpeg: ByteArray, val at: Long)
    /** One stretch of being on. A thread that finds itself replaced stops. */
    private inner class Run(@Volatile var preview: Boolean, private var before: Thread?) : Thread("lens") {
        @Volatile var wanted = true
        @Volatile var process: Process? = null
        @Volatile var last: Shot? = null

        override fun run() {
            // Never two at once: the one before has to let go first.
            before?.let { while (it.isAlive) runCatching { it.join() } }
            before = null
            var again = false
            while (wanted) {
                val programs = eye.open(again).also { again = true }
                if (programs == null) { if (wanted) refused(); break }
                for (program in programs) { if (!wanted) break; read(program) }
                show(null)
                interrupted() // forget it, so that closing is not cut short
                eye.close()
                if (wanted) runCatching { sleep(2000) }
            }
            show(null)
        }

        private fun read(program: List<String>) = runCatching {
            val p = ProcessBuilder(program).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            try {
                jpegs(p.inputStream) { jpeg ->
                    last = Shot(jpeg, System.nanoTime())
                    if (preview) runCatching { show(Image.makeFromEncoded(jpeg).toComposeImageBitmap()) }
                    wanted
                }
            } finally {
                p.destroy()
                p.onExit().join() // the next one can only open the camera once this one let go
            }
        }

        private fun show(image: ImageBitmap?) = synchronized(this@Lens) { if (current === this) picture = image }
    }

    @Volatile private var current: Run? = null
    private var newest: Run? = null

    fun on(preview: Boolean): Unit = synchronized(this) {
        if (!preview) picture = null
        current?.let { it.preview = preview; return }
        current = Run(preview, newest).apply { isDaemon = true; start() }
        newest = current
    }

    fun off(): Unit = synchronized(this) {
        current?.let { it.wanted = false; it.process?.destroy(); it.interrupt() }
        current = null
        picture = null
    }

    /** The newest picture, unless it is old because the camera stopped sending. */
    fun shot(): ByteArray? = current?.last?.takeIf { System.nanoTime() - it.at < 2_000_000_000 }?.jpeg
}
