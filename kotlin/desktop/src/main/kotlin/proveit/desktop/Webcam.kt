package proveit.desktop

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

/**
 * The webcam, read through ffmpeg. It is only open, with its light on, between
 * [on] and [off]. If it is missing or another app has it, this keeps trying.
 */
class Webcam(private val inputs: () -> List<List<String>> = ::cameras) {
    /** What it sees now, for the start screen. null while there is nothing. */
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set

    private class Shot(val jpeg: ByteArray, val at: Long)
    /** One stretch of being on. A thread that finds itself replaced stops. */
    private inner class Run(@Volatile var preview: Boolean) : Thread("webcam") {
        @Volatile var wanted = true
        @Volatile var process: Process? = null
        @Volatile var last: Shot? = null

        override fun run() {
            while (wanted) {
                for (input in inputs()) { if (!wanted) break; read(input) }
                show(null)
                if (wanted) runCatching { sleep(2000) }
            }
        }

        private fun read(input: List<String>) = runCatching {
            val p = ProcessBuilder(listOf("ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin") + input +
                listOf("-vf", "fps=10", "-c:v", "mjpeg", "-q:v", "4", "-pix_fmt", "yuvj420p", "-f", "mjpeg", "-"))
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            try {
                jpegs(p.inputStream) { jpeg ->
                    last = Shot(jpeg, System.nanoTime())
                    if (preview) runCatching { show(Image.makeFromEncoded(jpeg).toComposeImageBitmap()) }
                    wanted
                }
            } finally {
                p.destroy()
                p.waitFor() // the next one can only open the camera once this one let go
            }
        }

        private fun show(image: ImageBitmap?) = synchronized(this@Webcam) { if (current === this) picture = image }
    }

    @Volatile private var current: Run? = null

    fun on(preview: Boolean): Unit = synchronized(this) {
        if (!preview) picture = null
        current?.let { it.preview = preview; return }
        current = Run(preview).apply { isDaemon = true; start() }
    }

    fun off(): Unit = synchronized(this) {
        current?.let { it.wanted = false; it.process?.destroy(); it.interrupt() }
        current = null
        picture = null
    }

    /** The newest picture, unless it is old because the camera stopped sending. */
    fun shot(): ByteArray? = current?.last?.takeIf { System.nanoTime() - it.at < 2_000_000_000 }?.jpeg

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
