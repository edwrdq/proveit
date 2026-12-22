package proveit.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** What a running session shows. */
data class Face(val hours: String, val minutes: String, val tag: String?, val paused: Boolean = false, val onBreak: Boolean = false)

interface RecordingActions {
    fun pauseOrResume()
    fun end()
    /** To the corner, or back to the whole window. */
    fun resize()
}

/** Reference: design/screens/desktop-recording.png. */
@Composable
fun RecordingScreen(face: Face, act: RecordingActions, voice: @Composable () -> Unit = {}) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        // Ten hours and more need smaller digits.
        val part = if (face.hours.length > 1) 0.76f else 1f
        Row(Modifier.align(Alignment.TopCenter).padding(top = 62.u).height(560.u), Arrangement.spacedBy((34 * part).u), Alignment.CenterVertically) {
            Big(face.hours, 740 * part, 560 * part, color = Palette.chalk, spacing = -0.02)
            RecordingDot(!face.paused, Modifier.size((140 * part).u))
            Big(face.minutes, 740 * part, 560 * part, color = Palette.chalk, spacing = -0.02)
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 58.u, bottom = 108.u)) { voice() }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 56.u, end = 56.u, bottom = 36.u).height(64.u), Arrangement.SpaceBetween) {
            Box(Modifier.weight(1f, fill = false)) { Big(if (face.onBreak) "break" else face.tag.orEmpty(), 64, 64, color = Palette.chalk) }
            Press("shrink", act::resize) { Big("shrink", 64, 64, color = Palette.chalk) }
            val pause = if (face.paused) "resume" else "pause"
            Press(pause, act::pauseOrResume) { Big(pause, 64, 64, color = Palette.chalk) }
            HoldToEnd(act::end) { Big(it, 64, 64, color = Palette.chalk) }
        }
    }
}

/** Reference: design/screens/desktop-corner-timer.png. Fills its own small window, 372 x 128. */
@Composable
fun CornerTimer(face: Face, act: RecordingActions) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 372, maxHeight / 128)) {
        val size = if (face.hours.length > 1) 104 else 128
        Row(Modifier.fillMaxSize().padding(start = 22.u, end = 26.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Press("${face.hours} hours ${face.minutes} minutes, make it big again", act::resize) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.u), verticalAlignment = Alignment.CenterVertically) {
                    Big(face.hours, size, 128, color = Palette.chalk, spacing = -0.02)
                    RecordingDot(!face.paused, Modifier.size(26.u))
                    Big(face.minutes, size, 128, color = Palette.chalk, spacing = -0.02)
                }
            }
            Column {
                val pause = if (face.paused) "resume" else "pause"
                Press(pause, act::pauseOrResume, Modifier.width(82.u)) { Words(pause, 22, color = Palette.chalk) }
                HoldToEnd(act::end) { Words(it, 22, color = Palette.chalk) }
            }
        }
    }
}

/** Ending takes holding the word for a moment. A short click says so. A screen reader's click ends at once. */
@Composable
private fun HoldToEnd(end: () -> Unit, content: @Composable (String) -> Unit) {
    var word by remember { mutableStateOf("end") }
    val now by rememberUpdatedState(end)
    LaunchedEffect(word) { if (word == "hold") { delay(1500); word = "end" } }
    Box(Modifier.semantics { contentDescription = "end"; onClick { now(); true } }.pointerInput(Unit) {
        detectTapGestures(onPress = {
            // null: still held down when the time was up.
            if (withTimeoutOrNull(900) { tryAwaitRelease() } == null) now() else word = "hold"
        })
    }) { content(word) }
}
