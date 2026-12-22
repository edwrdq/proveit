package proveit.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as Picture
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import proveit.Session

/** Reads a picture away from the screen's thread. [width] makes it smaller, to save memory. [version] changes when the file does. */
@Composable
fun picture(file: File, width: Int? = null, version: Any? = null): ImageBitmap? = produceState<ImageBitmap?>(null, file, width, version) {
    value = withContext(Dispatchers.IO) {
        runCatching {
            val image = Picture.makeFromEncoded(file.readBytes())
            if (width == null || image.width <= width) image.toComposeImageBitmap()
            else Surface.makeRasterN32Premul(width, image.height * width / image.width).run {
                canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(this.width.toFloat(), height.toFloat()), SamplingMode.MITCHELL, null, true)
                makeImageSnapshot().toComposeImageBitmap()
            }
        }.getOrNull()
    }
}.value

/** The still, or the video playing in its place. */
@Composable
fun Footage(still: ImageBitmap?, video: File?, playing: Boolean, done: () -> Unit, modifier: Modifier = Modifier) {
    var frame by remember(playing) { mutableStateOf<ImageBitmap?>(null) }
    val end by rememberUpdatedState(done)
    LaunchedEffect(playing, video) {
        if (!playing || video == null) return@LaunchedEffect
        play(video) { frame = it }
        end()
    }
    Box(modifier.background(if (frame != null) Color.Black else if (still != null) Palette.night else Palette.ink).clipToBounds()) {
        // A playing video is shown whole. The still fills its place.
        val shown = frame
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (still != null) Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** ffmpeg plays it at its own speed (-re) and hands over the pictures. Ends with the video, or when cancelled. */
private suspend fun play(video: File, show: (ImageBitmap) -> Unit) {
    val p = withContext(Dispatchers.IO) {
        ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin", "-re", "-i", video.path, "-c:v", "mjpeg", "-q:v", "3", "-pix_fmt", "yuvj420p", "-f", "mjpeg", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }
    // Reading cannot be interrupted, but it ends when ffmpeg does.
    val watch = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]!!.let { job ->
        @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
        job.invokeOnCompletion(onCancelling = true) { p.destroy() }
    }
    try { withContext(Dispatchers.IO) { runCatching { jpegs(p.inputStream) { show(Picture.makeFromEncoded(it).toComposeImageBitmap()); true } } } }
    finally { p.destroy(); watch.dispose() }
}

/**
 * A strip of footage: a band of each session's still, joined in order, each as
 * wide as it was long. A session with no footage here is plain ink.
 */
@Composable
fun Strip(sessions: List<Session>, files: Files, modifier: Modifier) = Row(modifier.background(Palette.ink).clipToBounds()) {
    for (s in sessions) key(s.id) {
        val still = picture(files.still(s.id), 640)
        Box(Modifier.weight(maxOf(s.length, 1.0).toFloat()).fillMaxHeight()) {
            // Faces are above the middle, so a third of what is cut goes from the top.
            if (still != null) Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -1 / 3f))
        }
    }
}

/** The handwritten ??? of a day with nothing. */
@Composable
fun QuestionMarks(modifier: Modifier) = Canvas(modifier) {
    val scale = size.height / 246f
    drawContext.transform.scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero)
    drawContext.transform.translate(-795f, -52f)
    for (path in questionMarks) pen(path, 1f, Palette.ink, 15f)
}
