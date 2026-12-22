package proveit.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import proveit.Plan
import proveit.Tag

enum class Film { DESK, SCREEN }

/** What is picked on the start screen. Remembered for next time. */
data class Choice(
    val mode: Plan.Mode = Plan.Mode.STOPWATCH, val tag: String? = null, val timer: Int = 50, val work: Int = 25, val rest: Int = 5,
    /** The screen is never filmed unless somebody picks it: it can show messages and passwords. */
    val film: Film = Film.DESK,
)

/** Everything one can do on the start screen. */
interface StartActions {
    fun choose(choice: Choice)
    fun newTag()
    fun history()
    fun start()
    /** Minutes of the timer or the pomodoro. */
    fun changeNumbers(mode: Plan.Mode)
}

/** Reference: design/screens/desktop-start.png. [preview] is what would be filmed now. */
@Composable
fun StartScreen(choice: Choice, tags: List<Tag>, preview: ImageBitmap?, act: StartActions) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper).clipToBounds()) {
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            Column(Modifier.width(660.u).fillMaxHeight()) {
                Row(Modifier.padding(top = 66.u, start = 58.u)) {
                    Wordmark(Modifier.offset((-2).u).size(270.u, 74.u))
                    Spacer(Modifier.width(216.u))
                    Press("history", act::history, Modifier.padding(top = 16.u)) { Words("history", 22, underline = true) }
                }
                // Scrolls when there are more tags than fit. The edges of the pen circles
                // hang out to the left, so the padding is inside.
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // More tags than fit go on to the next line and push the modes down.
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.padding(top = 46.u, start = 58.u).width(560.u), horizontalArrangement = Arrangement.spacedBy(34.u), verticalArrangement = Arrangement.spacedBy(8.u)) {
                    tags.forEachIndexed { i, tag ->
                        val on = choice.tag == tag.id
                        Press(tag.name, { act.choose(choice.copy(tag = if (on) null else tag.id)) }, Modifier.penCircle(on, PenSize.SMALL, i), on) { Words(tag.name, 28) }
                    }
                    Press("new tag", act::newTag) { Words("new", 28, underline = true) }
                }
                Column(Modifier.padding(top = 38.u, start = 58.u, bottom = 11.u), Arrangement.spacedBy(18.u)) {
                    Mode("stopwatch", null, Plan.Mode.STOPWATCH, choice, act)
                    Mode("timer", if (choice.timer == 1) "1 minute" else "${choice.timer} minutes", Plan.Mode.TIMER, choice, act)
                    Mode("pomodoro", "${choice.work} / ${choice.rest}", Plan.Mode.POMODORO, choice, act)
                }
                }
                Row(Modifier.padding(start = 58.u, top = 8.u, bottom = 48.u), Arrangement.spacedBy(36.u)) {
                    Words("film", 28)
                    Pick("my desk", choice.film == Film.DESK, 1) { act.choose(choice.copy(film = Film.DESK)) }
                    Pick("my screen", choice.film == Film.SCREEN, 2) { act.choose(choice.copy(film = Film.SCREEN)) }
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

/** A browser puts this type a little higher in its line than Compose does. */
private const val MODE_UP = -19

@Composable
private fun Mode(word: String, numbers: String?, mode: Plan.Mode, choice: Choice, act: StartActions) {
    val on = choice.mode == mode
    // The circle goes around the numbers too.
    Row(Modifier.height(104.u).penCircle(on, PenSize.LARGE, mode.ordinal)) {
    Press(word, { act.choose(choice.copy(mode = mode)) }, Modifier.height(104.u), on) {
        Big(word, 108, 92, Modifier.offset(0.u, MODE_UP.u))
    }
    if (numbers != null) Press("change $numbers", { act.changeNumbers(mode) }, Modifier.padding(start = 14.u).align(Alignment.CenterVertically).offset(0.u, 17.u)) { Words(numbers, 28) }
}
}
