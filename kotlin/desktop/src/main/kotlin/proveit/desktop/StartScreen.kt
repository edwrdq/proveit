package proveit.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.serialization.Serializable
import proveit.Plan
import proveit.Tag

@Serializable enum class Source { DESK, SCREEN }

/** What is picked on the start screen. Remembered for next time. */
@Serializable
data class Choice(
    val mode: Plan.Mode = Plan.Mode.STOPWATCH, val tag: String? = null, val timer: Int = 50, val work: Int = 25, val rest: Int = 5,
    /** The screen is never filmed unless somebody picks it: it can show messages and passwords. */
    val film: Source = Source.DESK,
) {
    val plan get() = when (mode) {
        Plan.Mode.STOPWATCH -> Plan.stopwatch
        Plan.Mode.TIMER -> Plan.timer(timer)
        Plan.Mode.POMODORO -> Plan.pomodoro(work, rest)
    }
}

/** Everything one can do on the start screen. */
interface StartActions {
    fun choose(choice: Choice)
    fun addTag(name: String)
    fun renameTag(id: String, name: String)
    fun deleteTag(id: String)
    fun history()
    fun friends()
    fun start()
}

/** Reference: design/screens/desktop-start.png. [preview] is what would be filmed now. [sources] is what can be filmed: with only one there is nothing to pick. */
@Composable
fun StartScreen(choice: Choice, tags: List<Tag>, preview: ImageBitmap?, act: StartActions, sources: List<Source> = Source.entries) {
    val focus = LocalFocusManager.current
    // The tag whose name is being typed. "" is a new one.
    var editing by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
        // A click anywhere ends typing, before what was clicked hears of it.
        awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); focus.clearFocus() }
    }.background(Palette.paper).clipToBounds()) {
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            Column(Modifier.width(660.u).fillMaxHeight()) {
                Row(Modifier.padding(top = 66.u, start = 58.u)) {
                    Wordmark(Modifier.offset((-2).u).size(270.u, 74.u))
                    Row(Modifier.width(294.u).padding(top = 16.u), Arrangement.spacedBy(28.u, Alignment.End)) {
                        Press("friends", act::friends) { Words("friends", 22, underline = true) }
                        Press("history", act::history) { Words("history", 22, underline = true) }
                    }
                }
                // Scrolls when there are more tags than fit. The edges of the pen circles
                // hang out to the left, so the padding is inside.
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // More tags than fit go on to the next line and push the modes down.
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.padding(top = 46.u, start = 58.u).width(560.u), horizontalArrangement = Arrangement.spacedBy(34.u), verticalArrangement = Arrangement.spacedBy(8.u)) {
                    tags.forEachIndexed { i, tag ->
                        val on = choice.tag == tag.id
                        if (editing == tag.id) {
                            Field("tag name", tag.name, 28) { name -> editing = null; if (name != null) act.renameTag(tag.id, name) }
                            // On pressing: the click takes the field away, and this with it.
                            Box(Modifier.semantics { contentDescription = "delete ${tag.name}" }.pointerInput(tag.id) { awaitEachGesture { awaitFirstDown(); act.deleteTag(tag.id) } }) { Words("delete", 28, underline = true) }
                        } else Press(tag.name, { act.choose(choice.copy(tag = if (on) null else tag.id)) }, Modifier.penCircle(on, PenSize.SMALL, i).onRightClick { editing = tag.id }, on) { Words(tag.name, 28) }
                    }
                    if (editing == "") Field("tag name", "", 28) { name -> editing = null; if (name != null) act.addTag(name) }
                    else Press("new tag", { editing = "" }) { Words("new", 28, underline = true) }
                }
                Column(Modifier.padding(top = 38.u, start = 58.u, bottom = 11.u), Arrangement.spacedBy(18.u)) {
                    Modes(choice, act::choose)
                }
                }
                if (sources.size > 1) Row(Modifier.padding(start = 58.u, top = 8.u, bottom = 48.u), Arrangement.spacedBy(36.u)) {
                    Words("film", 28)
                    Pick("my desk", choice.film == Source.DESK, 1) { act.choose(choice.copy(film = Source.DESK)) }
                    Pick("my screen", choice.film == Source.SCREEN, 2) { act.choose(choice.copy(film = Source.SCREEN)) }
                }
            }
            // The picture gets whatever width the words leave.
            Box(Modifier.padding(start = 660.u, top = 40.u).fillMaxSize().background(Palette.ink)) {
                if (preview != null) Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Press("start", act::start, Modifier.align(Alignment.BottomEnd).offset(90.u, 170.u).size(440.u).clip(CircleShape).background(Palette.red)) {
                Big("start", 132, 240, Modifier.align(Alignment.TopCenter).offset((-24).u), Color.White)
            }
        }
    }
}

@Composable
private fun Pick(word: String, on: Boolean, shape: Int, pick: () -> Unit) = Press(word, pick, Modifier.penCircle(on, PenSize.SMALL, shape), on) { Words(word, 28) }

/** Puts a number that turns into a field when it is clicked: label, value, the words after it, and what a new value changes. */
private typealias NumberMaker = @Composable (String, Int, String, (Int) -> Choice) -> Unit

/** Stopwatch, timer and pomodoro with their numbers. Also for a room. */
@Composable
fun Modes(choice: Choice, choose: (Choice) -> Unit) {
    Mode("stopwatch", Plan.Mode.STOPWATCH, choice, choose)
    Mode("timer", Plan.Mode.TIMER, choice, choose) { number ->
        number("timer minutes", choice.timer, if (choice.timer == 1) " minute" else " minutes") { choice.copy(timer = it) }
    }
    Mode("pomodoro", Plan.Mode.POMODORO, choice, choose) { number ->
        number("work minutes", choice.work, " / ") { choice.copy(work = it) }
        number("break minutes", choice.rest, "") { choice.copy(rest = it) }
    }
}

@Composable
private fun Mode(word: String, mode: Plan.Mode, choice: Choice, choose: (Choice) -> Unit, numbers: (@Composable (NumberMaker) -> Unit)? = null) {
    val on = choice.mode == mode
    var editing by remember { mutableStateOf<String?>(null) }
    // The circle goes around the numbers too.
    Row(Modifier.height(104.u).penCircle(on, PenSize.LARGE, mode.ordinal)) {
        Press(word, { choose(choice.copy(mode = mode)) }, Modifier.height(104.u), on) { Big(word, 108, 92) }
        if (numbers != null) Row(Modifier.padding(start = 14.u).align(Alignment.CenterVertically).offset(0.u, 17.u)) {
            numbers { label, value, after, change ->
                if (editing == label) {
                    Field(label, "", 28, digits = true) { typed ->
                        editing = null
                        typed?.toIntOrNull()?.let { choose(change(it).copy(mode = mode)) }
                    }
                    Words(after, 28)
                } else Press("$label, $value", { choose(choice.copy(mode = mode)); editing = label }) { Words("$value$after", 28) }
            }
        }
    }
}

private fun Modifier.onRightClick(act: () -> Unit) = pointerInput(act) {
    awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) act() } }
}
