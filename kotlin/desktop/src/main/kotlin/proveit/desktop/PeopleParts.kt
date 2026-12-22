package proveit.desktop

import proveit.ui.*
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
            Press("$name, ${Times.length(s.length)}", { model.go(Page.Shared(s.id)) }) {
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
