package proveit.desktop

import proveit.ui.*
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.imageio.ImageIO
import proveit.Defaults

/**
 * Turns a session's frames into its video and its still, and deletes the frames
 * only once the video is known to be good. The folder is laid out as on the
 * iPhone: frames/000012.jpg, named by 5 second slot, then video.mp4 and still.jpg.
 *
 * ffmpeg does the video. It runs as a program of its own and comes with the app.
 */
class Film(private val ffmpeg: String = proveit.desktop.ffmpeg) {
    enum class Result { READY, NOTHING_FILMED, FAILED }

    fun make(folder: File): Result {
        val dir = folder.resolve("frames"); val video = folder.resolve("video.mp4"); val draft = folder.resolve("draft.mp4")
        val all = dir.listFiles { f -> f.extension == "jpg" }.orEmpty().sortedBy { it.name }
        val frames = all.filter { read(it) != null } // one cut short by a crash is left out
        if (frames.isEmpty()) {
            dir.deleteRecursively()
            return if (video.exists()) Result.READY else Result.NOTHING_FILMED
        }
        return try {
            ImageIO.write(slices(frames, 11, 1600, 640), "jpg", folder.resolve("still.jpg"))
            write(frames, draft)
            check(count(draft) == frames.size) { "the video has frames missing" }
            Files.move(draft.toPath(), video.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
            dir.deleteRecursively()
            Result.READY
        } catch (e: Exception) {
            System.err.println("video: ${e.message}")
            draft.delete()
            Result.FAILED // the frames stay, and the next launch tries again
        }
    }

    /** The same as on the iPhone: 960 on the longer side, about 1.5 Mbit/s, 30 frames a second. */
    private fun write(frames: List<File>, to: File) {
        val first = read(frames[0])!!
        val scale = minOf(1.0, 960.0 / maxOf(first.width, first.height))
        val w = (first.width * scale / 2).toInt() * 2; val h = (first.height * scale / 2).toInt() * 2 // H.264 wants even sizes
        val rate = "${Defaults.FRAMES_PER_SECOND}"
        val p = start("-y", "-f", "image2pipe", "-framerate", rate, "-c:v", "mjpeg", "-i", "-",
            "-vf", "scale=$w:$h:out_color_matrix=bt709:out_range=tv,format=yuv420p", "-c:v", "libx264", "-profile:v", "high", "-b:v", "1500k", "-maxrate", "3000k", "-bufsize", "3000k",
            "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-movflags", "+faststart", "-r", rate, to.path)
        // If ffmpeg stops early, writing fails. Its own words say why.
        runCatching { p.process.outputStream.use { out -> frames.forEach { f -> f.inputStream().use { it.copyTo(out) } } } }
        p.finish()
    }

    /** Reads the video from start to end: every frame must decode. */
    internal fun count(video: File): Int =
        Regex("frame=\\s*(\\d+)").findAll(start("-xerror", "-i", video.path, "-map", "0:v", "-f", "null", "-progress", "-", "-").finish()).lastOrNull()?.groupValues?.get(1)?.toInt() ?: 0

    /** How long the video is, in whole seconds. */
    fun seconds(video: File): Int = runCatching {
        // Asked for nothing but the input, ffmpeg describes it and gives up.
        val said = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", video.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        val (h, m, s) = Regex("Duration: (\\d+):(\\d+):([\\d.]+)").find(said)!!.destructured
        h.toInt() * 3600 + m.toInt() * 60 + s.toDouble()
    }.getOrDefault(1.0).let { maxOf(1, Math.round(it).toInt()) }

    private class Running(val process: Process) {
        private val said = StringBuilder()
        // Read all the time, because a full pipe would stop ffmpeg.
        private val reader = Thread { process.inputStream.bufferedReader().forEachLine { said.appendLine(it) } }.apply { isDaemon = true; start() }
        fun finish(): String {
            val code = process.waitFor()
            reader.join()
            check(code == 0) { "ffmpeg: ${said.takeLast(500)}" }
            return said.toString()
        }
    }

    private fun start(vararg args: String) = Running(ProcessBuilder(ffmpeg, "-hide_banner", "-loglevel", "error", *args).redirectErrorStream(true).start())

    companion object {
        fun read(f: File): BufferedImage? = runCatching { ImageIO.read(f) }.getOrNull()

        /** Vertical slices from across the session, earliest on the left. Slice n comes from place n in its frame, so they show one scene. */
        fun slices(frames: List<File>, count: Int, w: Int, h: Int): BufferedImage {
            val n = minOf(count, frames.size); val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = out.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            for (i in 0 until n) {
                val image = read(frames[(2 * i + 1) * frames.size / (2 * n)]) ?: continue // from the middle of each nth
                val s = maxOf(w.toDouble() / image.width, h.toDouble() / image.height)
                val iw = (image.width * s).toInt(); val ih = (image.height * s).toInt()
                g.setClip(w * i / n, 0, w * (i + 1) / n - w * i / n, h)
                g.drawImage(image, (w - iw) / 2, (h - ih) / 2, iw, ih, null)
            }
            g.dispose()
            return out
        }
    }
}
