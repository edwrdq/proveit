package proveit.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as Picture
import proveit.Feed
import proveit.ServerError
import proveit.Words as Times

/** The frame of every page about people: a big word, `back`, words on the left and what was shared on the right. */
@Composable
fun PeoplePage(title: String, back: () -> Unit, backWord: String = "back", right: (@Composable () -> Unit)? = null, foot: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper).clipToBounds()) {
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            if (right != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 160.u).width(600.u).fillMaxHeight()) { right() }
            Big(title, minOf(118f, 960f / (title.length * 0.4f)), 92, Modifier.offset(56.u, 46.u))
            Box(Modifier.align(Alignment.TopEnd).padding(top = 82.u, end = 58.u)) { Press(backWord, back) { Words(backWord, 22, underline = true) } }
            // The edges of the pen circles hang out to the left, so that padding is inside.
            Column(Modifier.padding(top = 150.u, bottom = (if (foot != null) 88 else 0).u).width((if (right != null) 600 else 1140).u).fillMaxHeight()
                .verticalScroll(rememberScrollState()).padding(start = 58.u, top = 10.u, bottom = 26.u), Arrangement.spacedBy(24.u), content = content)
            if (foot != null) Box(Modifier.align(Alignment.BottomStart).padding(start = 58.u, bottom = 32.u)) { foot() }
        }
    }

/** Words next to each other, and more of them on the next line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Flow(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(modifier, Arrangement.spacedBy(34.u), Arrangement.spacedBy(4.u)) { content() }

private fun words(e: Throwable) = (e as? ServerError)?.message ?: "did not work"

/** Runs something that waits for the server, away from the screen. Says what went wrong, or null. */
private suspend fun attempt(work: () -> Unit): String? = withContext(Dispatchers.IO) { runCatching(work).exceptionOrNull()?.let(::words) }

/** A word that does something. [asks] wants a second click and says so by changing the word, instead of opening a popup. */
@Composable
fun ActionWord(word: String, asks: String? = null, size: Int = 26, underline: Boolean = false, modifier: Modifier = Modifier, picked: Boolean? = null, act: () -> Unit) {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val shown = problem ?: if (asking) asks ?: word else word
    Press(shown, {
        if (asks != null && !asking) { asking = true; problem = null; return@Press }
        if (working) return@Press
        working = true
        scope.launch { problem = attempt(act); working = false; asking = false }
    }, modifier, picked) { Words(shown, size, underline = underline) }
}

/** A word that only turns to another page. */
@Composable
fun PageWord(word: String, size: Int = 26, underline: Boolean = false, go: () -> Unit) = Press(word, go) { Words(word, size, underline = underline) }

/** The ink button. What went wrong stands next to it. */
@Composable
fun SolidWord(word: String, enabled: Boolean = true, act: () -> Unit) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.u)) {
        Press(word, { if (enabled && !working) { working = true; scope.launch { problem = attempt(act); working = false } } }, Modifier.background(Palette.ink).height(56.u).padding(horizontal = 32.u)) {
            Words(if (working) "wait" else word, 24, Modifier.align(Alignment.Center), color = Palette.paper)
        }
        problem?.let { Words(it, 22) }
    }
}

/** One line to type in, underlined, with the word that sends it. */
@Composable
fun Entry(hint: String, send: String, start: String = "", digits: Boolean = false, act: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(start) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() {
        val value = text.trim()
        if (value.isEmpty() || working) return
        working = true
        scope.launch { problem = attempt { act(value) }; working = false }
    }
    Column {
        Words(hint, 22)
        val thick = 2.u; val ink = Palette.ink
        CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(ink, ink.copy(alpha = .15f))) {
            BasicTextField(text, { text = if (digits) it.filter(Char::isDigit).take(8) else it.take(200) },
                Modifier.width(440.u).drawBehind { drawLine(ink, Offset(0f, size.height), Offset(size.width, size.height), thick.toPx()) }.semantics { contentDescription = hint }
                    .focusRequester(focus)
                    .onPreviewKeyEvent { (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)).also { enter -> if (enter) go() } },
                singleLine = true, cursorBrush = SolidColor(ink), textStyle = wordStyle(28))
        }
        Row(Modifier.padding(top = 20.u), Arrangement.spacedBy(20.u), Alignment.CenterVertically) {
            Press(send, ::go, Modifier.background(ink).height(56.u).padding(horizontal = 32.u)) { Words(if (working) "wait" else send, 24, Modifier.align(Alignment.Center), color = Palette.paper) }
            problem?.let { Words(it, 22) }
        }
    }
}

/** `voice`, circled while it is on, and `mute` next to it. */
@Composable
fun VoiceWords(people: People, group: String, color: androidx.compose.ui.graphics.Color = Palette.ink, size: Int = 26) = Row(horizontalArrangement = Arrangement.spacedBy(34.u)) {
    val on = people.voiceOn
    Press("voice", { people.voice.toggle(group) }, Modifier.penCircle(on, PenSize.SMALL, 1, color), on) { Words("voice", size, color = color) }
    if (on) { val word = if (people.muted) "unmute" else "mute"; Press(word, people.voice::mute) { Words(word, size, color = color) } }
    people.voiceProblem?.let { Words(it, 22, color = color) }
}

/** The still of something shared. It is kept in memory only. */
@Composable
fun remoteStill(people: People, share: String): ImageBitmap? = produceState<ImageBitmap?>(null, share) {
    value = withContext(Dispatchers.IO) { runCatching { people.account.still(share)?.let { Picture.makeFromEncoded(it).toComposeImageBitmap() } }.getOrNull() }
}.value

/** Shared sessions along the right edge: the longer, the wider. */
@Composable
fun Shares(model: Model, shares: List<Feed.Share>, byName: Boolean = true) {
    val longest = shares.maxOfOrNull { it.length } ?: 1.0
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 26.u, bottom = 26.u), verticalArrangement = Arrangement.spacedBy(16.u), horizontalAlignment = Alignment.End) {
        items(shares, { it.id }) { s ->
            val name = if (byName) s.by.username else runCatching { LocalDate.parse(s.day).format(DateTimeFormatter.ofPattern("d MMM")).lowercase() }.getOrDefault("")
            Press("$name, ${Times.length(s.length)}", { model.go(Model.Page.Shared(s.id)) }) {
                Row(Modifier.height(104.u), Arrangement.spacedBy(22.u), Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.End) { Big(name, 44, 44); Big(Times.length(s.length), 44, 44) }
                    val still = remoteStill(model.people, s.id)
                    Box(Modifier.width((400 * s.length / maxOf(longest, 1.0)).coerceAtLeast(24.0).u).fillMaxHeight().background(Palette.ink).clipToBounds()) {
                        if (still != null) Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
        }
    }
}
