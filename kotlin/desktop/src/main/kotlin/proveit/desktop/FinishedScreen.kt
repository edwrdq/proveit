package proveit.desktop

import proveit.ui.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import proveit.Words

interface FinishedActions {
    fun share()
    fun saveVideo()
    fun done()
    fun play()
    val shareWord get() = "share"
    val saveWord get() = "save video"
    /** To friends and groups. null without an account. */
    val send: (() -> Unit)? get() = null
}

/** Reference: design/screens/desktop-finished.png. [note] stands where the video's length goes while there is none. */
@Composable
fun FinishedScreen(length: Double, tag: String?, video: Int?, note: String?, act: FinishedActions, footage: @Composable (Modifier) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper)) {
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            // The words keep their 240 at the bottom, and the footage gets the rest.
            Box(Modifier.fillMaxSize().padding(top = 40.u, bottom = 240.u).background(Palette.night)) {
                footage(Modifier.fillMaxSize())
                Signature(Modifier.align(Alignment.BottomEnd).padding(end = 44.u, bottom = 158.u).size(145.u, 74.u))
            }
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(208.u).padding(start = 54.u, end = 56.u), Arrangement.SpaceBetween) {
                val words = Words.length(length) + if (tag == null) "" else " of $tag"
                BoxWithConstraints(Modifier.weight(1f)) {
                    // A long tag makes the line smaller. A letter is about 0.36 of its size wide.
                    val room = maxWidth / LocalUnit.current
                    val size = minOf(178f, room / (words.length * 0.36f))
                    Big(words, size, 150, spacing = -0.015)
                }
                Column(Modifier.width(226.u), Arrangement.spacedBy(6.u)) {
                    if (video != null) Press("copy the video", act::share, Modifier.fillMaxWidth().height(60.u).background(Palette.ink)) { Words(act.shareWord, 26, Modifier.align(Alignment.Center), color = Palette.paper) }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        if (video != null) Press(act.saveWord, act::saveVideo) { Words(act.saveWord, 24) } else Words(note.orEmpty(), 24)
                        Press("done", act::done) { Words("done", 24) }
                    }
                    if (video != null) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            PlayWord(video, 24, act::play)
                            act.send?.let { Press("friends", it) { Words("friends", 24) } }
                        }
                    }
                }
            }
        }
    }

@Composable
fun PlayWord(video: Int, size: Int, play: () -> Unit) {
    val seconds = if (video == 1) "1 second" else "$video seconds"
    Press("play, $seconds", play) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.u), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(18.u, 22.u)) {
                drawPath(Path().apply { lineTo(this@Canvas.size.width, this@Canvas.size.height / 2); lineTo(0f, this@Canvas.size.height); close() }, Palette.ink)
            }
            Words(seconds, size)
        }
    }
}
