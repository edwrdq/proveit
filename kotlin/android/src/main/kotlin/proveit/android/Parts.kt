package proveit.android

import androidx.compose.ui.platform.LocalConfiguration
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import proveit.Session
import proveit.ui.*

/** The size of the screen, and what the phone itself covers of it. The designs are 390 x 844. */
class Frame(val width: Dp, val height: Dp, private val unit: Dp, status: Dp, bar: Dp) {
    /** Where the designs' 44 points from the top end up below the camera hole. */
    val top = maxOf(unit * 44, status)
    /** How much higher than designed the lowest words sit, above a bar with buttons. */
    val low = maxOf(0.dp, bar - unit * 24)
    val across get() = width / unit
}

/** A page from edge to edge. */
@Composable
fun Whole(color: Color = Palette.paper, modifier: Modifier = Modifier, content: @Composable BoxScope.(Frame) -> Unit) = BoxWithConstraints(modifier.fillMaxSize().background(color).clipToBounds()) {
    val unit = minOf(maxWidth / 390, maxHeight / 844)
    val status = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues()
    CompositionLocalProvider(LocalUnit provides unit) { content(Frame(maxWidth, maxHeight, unit, status.calculateTopPadding(), status.calculateBottomPadding())) }
}

/** The frame of the pages about people: a big word, and what follows below. No `back`: the phone has its own. */
@Composable
fun BigPage(title: String, content: @Composable ColumnScope.(Frame) -> Unit) = Whole { f ->
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(top = f.top, bottom = f.low + 40.u)) {
        BigLines(listOf(title), 80, f.width - 52.u, Modifier.padding(start = 26.u, bottom = 18.u))
        content(f)
    }
}

/** What most of a page is in: the margin on the sides, and space between the parts. */
@Composable
fun Margin(gap: Number = 26, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 26.u), Arrangement.spacedBy(gap.u), content = content)

/** Big words in tight lines. All of them shrink together until the longest fits, and one that would become too small ends in "…". */
@Composable
fun BigLines(lines: List<String>, size: Number, width: Dp, modifier: Modifier = Modifier, color: Color = Palette.ink) {
    val measure = rememberTextMeasurer(); val density = LocalDensity.current; val room = with(density) { width.toPx() }
    val full = with(density) { size.u.toPx() }
    fun wide(text: String, px: Float) = measure.measure(text, TextStyle(fontSize = with(density) { px.toSp() }, fontWeight = FontWeight.ExtraBold, fontFamily = Type.big, letterSpacing = (-0.015).em), softWrap = false, maxLines = 1).size.width + 1f
    val fits = remember(lines, room, full) { room / (lines.maxOfOrNull { wide(it, full) } ?: 1f) }
    val shrink = fits.coerceIn(0.4f, 1f)
    val s = size.toFloat() * shrink
    Column(modifier.semantics(mergeDescendants = true) {}) {
        for (line in lines) {
            val shown = remember(line, s, room) { var t = line; while (fits < 0.4f && t.length > 2 && wide(t, full * shrink) > room + 1) t = t.removeSuffix("…").dropLast(1).trimEnd() + "…"; t }
            Big(shown, s, s * 92 / 118, if (shown == line) Modifier else Modifier.semantics { contentDescription = line }, color, -0.015)
        }
    }
}

/** Words next to each other, and more of them on the next line. */
@Composable
fun Flow(across: Number = 24, down: Number = 0, modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) = FlowRow(modifier, Arrangement.spacedBy(across.u), Arrangement.spacedBy(down.u), content = content)

/** An underlined word that goes somewhere. */
@Composable
fun Link(word: String, size: Number = 22, color: Color = Palette.ink, modifier: Modifier = Modifier, go: () -> Unit) = Press(word, go, modifier) { Words(word, size, color = color, underline = true) }

/** One of several, circled when it is picked. */
@Composable
fun Pick(word: String, on: Boolean, shape: Int, size: Number = 22, pick: () -> Unit) = Press(word, pick, Modifier.penCircle(on, PenSize.SMALL, shape), on) { Words(word, size) }

@Composable
fun Act(word: String, asks: String? = null, modifier: Modifier = Modifier, picked: Boolean? = null, act: () -> Unit) = ActionWord(word, asks, 24, false, modifier, picked, act)

/** The top of a big red circle, rising from the bottom of the screen. [rise] is how much of it shows. */
@Composable
fun BoxScope.StartCircle(rise: Number = 254, start: () -> Unit) = Press("start", start, Modifier.align(Alignment.BottomCenter).offset(y = (460 - rise.toFloat()).u).requiredSize(460.u).clip(CircleShape).background(Palette.red)) {
    Big("start", 112, 210, Modifier.align(Alignment.TopCenter), Color.White)
}

/** Reads a picture away from the screen's thread, about [width] wide. [version] changes when the file does. */
@Composable
fun picture(file: File, width: Int = 1080, version: Any? = null): ImageBitmap? = produceState<ImageBitmap?>(null, file, width, version) {
    value = withContext(Dispatchers.IO) { runCatching { Film.read(file, width)?.asImageBitmap() }.getOrNull() }
}.value

/** The still of something shared. It is kept in memory only. */
@Composable
fun remoteStill(people: People, share: String): ImageBitmap? = produceState<ImageBitmap?>(null, share) {
    value = withContext(Dispatchers.IO) { runCatching { people.account.still(share)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size).asImageBitmap() } }.getOrNull() }
}.value

@Composable
fun Filled(image: ImageBitmap?, modifier: Modifier = Modifier, empty: Color = Palette.ink, up: Float = 0f) = Box(modifier.background(empty).clipToBounds()) {
    if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, up))
}

/** A video from a file, once, in the space it is given. */
@Composable
fun Player(video: File, done: () -> Unit, modifier: Modifier = Modifier) {
    val end by rememberUpdatedState(done)
    val player = remember(video) { MediaPlayer() }
    DisposableEffect(video) { onDispose { player.release() } }
    var shape by remember(video) { mutableStateOf<Float?>(null) }
    // Shown whole, with black beside it.
    Box(modifier.background(Color.Black), Alignment.Center) {
        AndroidView({ context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                        runCatching {
                            player.setSurface(Surface(s))
                            player.setDataSource(video.path)
                            player.setOnVideoSizeChangedListener { _, w, h -> if (h > 0) shape = w.toFloat() / h }
                            player.setOnPreparedListener { it.start() }
                            player.setOnCompletionListener { end() }
                            player.setOnErrorListener { _, _, _ -> end(); true }
                            player.prepareAsync()
                        }.onFailure { end() }
                    }
                    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
                    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
                }
            }
        }, shape?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
    }
}

/** The still with a play button and the wordmark. Playing happens in its place. */
@Composable
fun Footage(model: Model, session: Session, modifier: Modifier) {
    var playing by remember(session.id) { mutableStateOf(false) }
    val video = model.video(session.id)
    LaunchedEffect(session.id) { model.look(session.id) }
    Box(modifier.background(Palette.night).clipToBounds()) {
        if (playing) return@Box Press("stop", { playing = false }, Modifier.fillMaxSize()) { Player(model.files.video(session.id), { playing = false }, Modifier.fillMaxSize()) }
        Filled(picture(model.files.still(session.id), version = video), Modifier.fillMaxSize(), Palette.night)
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 26.u, end = 26.u, bottom = 20.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            when (video) {
                is Video.Ready -> PlayWord(video.seconds) { playing = true }
                Video.Making -> Words("making the video", 22, color = Color.White)
                Video.Failed -> Press("try again", { model.make(session.id) }) { Words("try again", 22, color = Color.White) }
                else -> Spacer(Modifier)
            }
            Signature(Modifier.size(109.u, 56.u))
        }
    }
}

@Composable
fun PlayWord(seconds: Int, play: () -> Unit) {
    val words = if (seconds == 1) "1 second" else "$seconds seconds"
    Press("play, $words", play) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.u), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(18.u, 22.u)) { drawPath(Path().apply { lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, Color.White) }
            Words(words, 22, color = Color.White)
        }
    }
}

/** A strip of footage: a band of each session's still, joined in order, each as wide as it was long. Without footage it is plain ink. */
@Composable
fun Strip(sessions: List<Session>, files: Files, modifier: Modifier) = Row(modifier.background(Palette.ink).clipToBounds()) {
    for (s in sessions) key(s.id) {
        // Faces are above the middle, so a third of what is cut goes from the top.
        Box(Modifier.weight(maxOf(s.length, 1.0).toFloat()).fillMaxHeight()) { Filled(picture(files.still(s.id), 540), Modifier.fillMaxSize(), up = -1 / 3f) }
    }
}

/** The phone's language, for the names of days and the first day of the week. */
@Composable
fun language(): java.util.Locale = LocalConfiguration.current.locales[0]
