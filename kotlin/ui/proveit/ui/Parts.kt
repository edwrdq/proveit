package proveit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import proveit.ServerError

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
    }, modifier, picked) { Words(shown, size, underline = underline, wrap = true) }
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
        Press(word, { if (enabled && !working) { working = true; scope.launch { problem = attempt(act); working = false } } }, Modifier.background(Palette.ink).heightIn(min = 56.u).padding(horizontal = 32.u)) {
            Words(if (working) "wait" else word, 24, Modifier.align(Alignment.Center), color = Palette.paper)
        }
        problem?.let { Words(it, 22) }
    }
}

/** One line to type in, underlined, with the word that sends it. */
@Composable
fun Entry(hint: String, send: String, start: String = "", digits: Boolean = false, width: Int = 440, keyboard: KeyboardType = if (digits) KeyboardType.Number else KeyboardType.Text, act: (String) -> Unit) {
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
                Modifier.width(width.u).drawBehind { drawLine(ink, Offset(0f, size.height), Offset(size.width, size.height), thick.toPx()) }.semantics { contentDescription = hint }
                    .focusRequester(focus)
                    .onPreviewKeyEvent { (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)).also { enter -> if (enter) go() } },
                singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = keyboard, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }), cursorBrush = SolidColor(ink), textStyle = wordStyle(28))
        }
        Row(Modifier.padding(top = 20.u), Arrangement.spacedBy(20.u), Alignment.CenterVertically) {
            Press(send, ::go, Modifier.background(ink).heightIn(min = 56.u).padding(horizontal = 32.u)) { Words(if (working) "wait" else send, 24, Modifier.align(Alignment.Center), color = Palette.paper) }
            problem?.let { Words(it, 22) }
        }
    }
}

/** `voice`, circled while it is on, and `mute` next to it. */
@Composable
fun VoiceWords(people: People, group: String, color: Color = Palette.ink, size: Int = 26) = Row(horizontalArrangement = Arrangement.spacedBy(34.u)) {
    val on = people.voiceOn
    Press("voice", { people.voice.toggle(group) }, Modifier.penCircle(on, PenSize.SMALL, 1, color), on) { Words("voice", size, color = color) }
    if (on) { val word = if (people.muted) "unmute" else "mute"; Press(word, people.voice::mute) { Words(word, size, color = color) } }
    people.voiceProblem?.let { Words(it, 22, color = color) }
}

