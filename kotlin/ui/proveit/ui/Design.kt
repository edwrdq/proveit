package proveit.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object Palette {
    /** Words on black, and the page itself in the light. */
    val chalk = Color(0xFFF3EDE0)
    val night = Color(0xFF17130F)
    /** In the dark, paper and ink change places. Set by [followTheme]. */
    var dark by mutableStateOf(false)
    val paper get() = if (dark) night else chalk
    val ink get() = if (dark) chalk else night
    val red = Color(0xFFD6361F) // recording, and nothing else
}

/** True where nothing should move: with reduced motion, and in the pictures the tests draw. */
val LocalStill = staticCompositionLocalOf { false }

/** One design pixel. The designs are 1200 x 760, or 390 x 844 for a phone, and everything grows with the screen. */
val LocalUnit = staticCompositionLocalOf { 1.dp }
val Number.u: Dp @Composable get() = LocalUnit.current * toFloat()

/** The two typefaces of the design. Every system loads them its own way, and sets them before the first screen. */
object Type { lateinit var big: FontFamily; lateinit var words: FontFamily }

/** How much bigger than designed somebody wants to read [Words]. [Big] already fills the screen. */
val LocalTextScale = staticCompositionLocalOf { 1f }

@Composable private fun Dp.text(): TextUnit = with(LocalDensity.current) { toSp() }
private val LocalDensity get() = androidx.compose.ui.platform.LocalDensity

/** Lines as in CSS: the space of a line is split evenly above and below the letters. */
private val evenLines = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** The big condensed type, for words and numbers. */
@Composable
fun Big(text: String, size: Number, line: Number, modifier: Modifier = Modifier, color: Color = Palette.ink, spacing: Double = -0.01) {
    // The letters are 1.2 times their size high. In a line lower than that, Compose
    // makes the line higher. A browser, and so the design, keeps the line and lets
    // the letters hang out evenly above and below.
    val high = line.u
    BasicText(text, modifier.layout { measurable, limits ->
        val letters = measurable.measure(limits.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val h = high.roundToPx()
        layout(letters.width, h) { letters.place(0, (h - letters.height) / 2) }
    }, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible, style = TextStyle(color, size.u.text(), FontWeight.ExtraBold, fontFamily = Type.big,
        letterSpacing = spacing.em, lineHeight = line.u.text(), lineHeightStyle = evenLines))
}

/** Everything that is not big. */
@Composable
fun Words(text: String, size: Number, modifier: Modifier = Modifier, line: Number = 44, color: Color = Palette.ink, underline: Boolean = false, wrap: Boolean = false) {
    val scale = LocalTextScale.current
    @Suppress("NAME_SHADOWING") val size = size.toFloat() * scale; @Suppress("NAME_SHADOWING") val line = line.toFloat() * scale
    val gap = 5.u; val thick = 2.u
    val base = size.u
    BasicText(text, if (!underline) modifier else modifier.drawBehind {
        // The letters stand a third of their size below the middle of the line.
        val y = this.size.height / 2 + base.toPx() * 0.33f + gap.toPx()
        drawLine(color, Offset(0f, y), Offset(this.size.width, y), thick.toPx())
    }, maxLines = if (wrap) Int.MAX_VALUE else 1, softWrap = wrap, style = TextStyle(color, size.u.text(), FontWeight.Bold, fontFamily = Type.words, lineHeight = line.u.text(), lineHeightStyle = evenLines))
}

/** The type of [Words], for something that is typed. */
@Composable
fun wordStyle(size: Number) = TextStyle(Palette.ink, (size.toFloat() * LocalTextScale.current).u.text(), FontWeight.Bold, fontFamily = Type.words, lineHeight = (44 * LocalTextScale.current).u.text(), lineHeightStyle = evenLines)

/** Something to press that is only its own words: no box and no shade. */
@Composable
fun Press(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, picked: Boolean? = null, onHold: (() -> Unit)? = null, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.semantics { contentDescription = label; if (picked != null) selected = picked }
        .combinedClickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onLongClick = onHold, onLongClickLabel = if (onHold != null) "change" else null, onClick = onClick), content = content)

private fun resource(name: String) = object {}.javaClass.getResourceAsStream("/$name")!!.bufferedReader().readText()
private fun svg(d: String) = PathParser().parsePathString(d).toPath()

/** Draws the first [part] of a path, as a pen would. */
internal fun DrawScope.pen(path: Path, part: Float, color: Color, width: Float) {
    if (part <= 0f) return
    val measure = PathMeasure().apply { setPath(path, false) }
    val drawn = if (part >= 1f) path else Path().also { measure.getSegment(0f, measure.length * part, it) }
    drawPath(drawn, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

enum class PenSize(val key: String, val side: Int, val top: Int, val millis: Int) { SMALL("small", 14, 2, 400), LARGE("large", 24, 11, 550) }

private val penShapes: Map<PenSize, List<Path>> by lazy {
    val all = Json.parseToJsonElement(resource("pen-circles.json")).jsonObject
    PenSize.entries.associateWith { size -> all.getValue(size.key).jsonArray.map { svg(it.jsonPrimitive.content) } }
}

/** Puts a hand-drawn circle around what is picked. Neighbours pass different [shape]s. */
@Composable
fun Modifier.penCircle(shown: Boolean, size: PenSize, shape: Int, color: Color = Palette.ink): Modifier {
    val still = LocalStill.current
    val part = remember { Animatable(if (shown && still) 1f else 0f) }
    LaunchedEffect(shown) {
        // Drawing takes a moment. Rubbing out does not.
        if (shown && !still) part.animateTo(1f, tween(size.millis, easing = CubicBezierEasing(.45f, .1f, .4f, 1f))) else part.snapTo(if (shown) 1f else 0f)
    }
    val side = size.side.u; val top = size.top.u; val width = 3.u
    val shapes = penShapes.getValue(size)
    return drawBehind {
        val path = Path().apply {
            addPath(shapes[shape % shapes.size])
            transform(Matrix().apply {
                translate(-side.toPx(), -top.toPx())
                scale((this@drawBehind.size.width + 2 * side.toPx()) / 200f, (this@drawBehind.size.height + 2 * top.toPx()) / 100f)
            })
        }
        pen(path, part.value, color, width.toPx())
    }
}

private fun strokes(file: String) = Regex(" d=\"([^\"]+)\"").findAll(resource(file)).map { svg(it.groupValues[1]) }.toList()
private val wordmark: List<Path> by lazy { strokes("wordmark-full.svg") }
internal val shortWordmark: List<Path> by lazy { strokes("wordmark.svg") }
internal val questionMarks: List<Path> by lazy { strokes("question-marks.svg") }
private var written = false // once per launch

/** The handwritten wordmark. It writes itself stroke by stroke, and the red dot comes last. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, color: Color = Palette.ink) {
    val done = LocalStill.current || written
    val strokes = wordmark.size
    val time = remember { Animatable(if (done) strokes + 1f else 0f) }
    LaunchedEffect(Unit) { if (!done) { written = true; time.animateTo(strokes + 1f, tween(2440, 250, LinearEasing)) } }
    Canvas(modifier.semantics { contentDescription = "proveit" }) {
        // The box of the drawing is 1400 x 384, starting at 40, 36.
        val scale = size.height / 384f
        drawContext.transform.scale(scale, scale, Offset.Zero)
        drawContext.transform.translate(-40f, -36f)
        wordmark.forEachIndexed { i, path -> pen(path, (time.value - i).coerceIn(0f, 1f), color, 17f) }
        if (time.value >= strokes + 1f) drawCircle(Palette.red, 20f, Offset(1384f, 272f))
    }
}

/** Only the name, as a signature on footage. */
@Composable
fun Signature(modifier: Modifier = Modifier, color: Color = Color.White) = Canvas(modifier.semantics { contentDescription = "proveit" }) {
    val scale = size.height / 384f
    drawContext.transform.scale(scale, scale, Offset.Zero)
    drawContext.transform.translate(-40f, -36f)
    for (path in shortWordmark) pen(path, 1f, color, 17f)
}

/** Blinks every 1.6 seconds: on for the first 55%, then off, with no fade. Paused means solid. */
@Composable
fun RecordingDot(blinks: Boolean, modifier: Modifier = Modifier) {
    val still = LocalStill.current
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(blinks, still) {
        on = true
        while (blinks && !still) { delay(880); on = false; delay(720); on = true }
    }
    Canvas(modifier) { if (on) drawCircle(Palette.red) }
}

/** The place of a word in which one types. Enter or a click elsewhere saves, Escape does not. */
@Composable
fun Field(label: String, start: String, size: Number, modifier: Modifier = Modifier, digits: Boolean = false, done: (String?) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    var had by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) } // so that it is saved once
    val focus = remember { FocusRequester() }
    fun leave(value: String?) { if (!over) { over = true; done(value) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val thick = 2.u; val least = if (digits) 20.u else 90.u
    CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(Palette.ink, Palette.ink.copy(alpha = .15f))) { BasicTextField(text, { new -> text = if (digits) new.copy(text = new.text.filter(Char::isDigit).take(3)) else new },
        modifier.width(IntrinsicSize.Min).widthIn(min = least).drawBehind { drawLine(Palette.ink, Offset(0f, this.size.height * .88f), Offset(this.size.width, this.size.height * .88f), thick.toPx()) }
            .semantics { contentDescription = label }
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) had = true else if (had) leave(text.text) }
            .onPreviewKeyEvent {
                when {
                    it.type != KeyEventType.KeyDown -> false
                    it.key == Key.Enter || it.key == Key.NumPadEnter -> { leave(text.text); true }
                    it.key == Key.Escape -> { leave(null); true }
                    else -> false
                }
            },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (digits) KeyboardType.Number else KeyboardType.Text, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { leave(text.text) }),
        singleLine = true, cursorBrush = SolidColor(Palette.ink),
        textStyle = wordStyle(size)) }
}

/** The handwritten ??? of a day with nothing. */
@Composable
fun QuestionMarks(modifier: Modifier) = Canvas(modifier) {
    val scale = size.height / 246f
    drawContext.transform.scale(scale, scale, Offset.Zero)
    drawContext.transform.translate(-795f, -52f)
    for (path in questionMarks) pen(path, 1f, Palette.ink, 15f)
}

/** One of the pen circles in its box of 200 x 100, for something that draws it by itself. */
fun penShape(size: PenSize, shape: Int): Path = penShapes.getValue(size)[shape]
