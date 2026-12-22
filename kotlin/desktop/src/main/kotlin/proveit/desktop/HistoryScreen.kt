package proveit.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import proveit.History
import proveit.Period
import proveit.Session
import proveit.Tag
import proveit.Words as Times

private fun LocalDate.words(pattern: String) = format(DateTimeFormatter.ofPattern(pattern)).lowercase()

interface HistoryActions {
    fun show(period: Period, offset: Int)
    fun open(day: LocalDate)
    fun back()
}

/** Reference: design/screens/desktop-history.png, which has only the week. Month and all follow the iPhone's. */
@Composable
fun HistoryScreen(sessions: List<Session>, period: Period, offset: Int, files: Files, act: HistoryActions, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) =
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper)) {
        val history = History(sessions, period, offset, now, zone, WeekFields.of(Locale.getDefault()).firstDayOfWeek)
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            val total = Times.length(history.total).split(" ")
            Column(Modifier.offset(50.u, 72.u).semantics { contentDescription = total.joinToString(" ") }) {
                // Hundreds of hours need smaller digits.
                val size = minOf(296f, 440f / (total.maxOf { it.length } * 0.45f))
                for (part in total) Big(part, size, 226 * size / 296, spacing = -0.02)
            }
            Row(Modifier.offset(70.u, 586.u), Arrangement.spacedBy(40.u)) {
                Period.entries.forEachIndexed { i, p ->
                    val word = p.name.lowercase()
                    Press(word, { act.show(p, 0) }, Modifier.penCircle(period == p, PenSize.SMALL, i), period == p) { Words(word, 24) }
                }
            }
            Row(Modifier.offset(56.u, 668.u), Arrangement.spacedBy(40.u)) {
                Link("back", act::back)
                if (period != Period.ALL) {
                    if (history.entries[0].day.toString() > (sessions.firstOrNull()?.day ?: "9999")) Link("earlier") { act.show(period, offset - 1) }
                    if (offset < 0) Link("later") { act.show(period, offset + 1) }
                }
            }
            Column(Modifier.offset(500.u).width(700.u).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 62.u, bottom = 26.u)) {
                when (period) {
                    Period.WEEK -> Column(verticalArrangement = Arrangement.spacedBy(14.u)) {
                        for (e in history.entries) DayRow(e.day.words("EEE"), e.sessions, e.total, history.longest, files, e.state == History.State.FUTURE) { act.open(e.day) }
                    }
                    Period.MONTH -> Month(history, files, act)
                    Period.ALL -> Column(verticalArrangement = Arrangement.spacedBy(14.u)) {
                        val months = history.entries.groupBy { it.day.withDayOfMonth(1) }.toSortedMap(reverseOrder())
                        val longest = months.values.maxOf { m -> m.sumOf { it.total } }
                        for ((first, days) in months) {
                            val all = days.flatMap { it.sessions }
                            // A strip has room for a few slices, so a busy month shows some of its sessions, spread evenly.
                            val some = if (all.size > 12) List(12) { all[it * all.size / 12] } else all
                            DayRow(first.words("MMM yy"), some, days.sumOf { it.total }, longest, files, false, null)
                        }
                    }
                }
            }
        }
    }

@Composable
private fun Link(word: String, click: () -> Unit) = Press(word, click) { Words(word, 24, underline = true) }

/** One line: footage as wide as the time was long, and next to it the name and the time. */
@Composable
private fun DayRow(name: String, sessions: List<Session>, total: Double, longest: Double, files: Files, future: Boolean, open: (() -> Unit)?) {
    if (sessions.isEmpty()) {
        Row(Modifier.height(84.u), Arrangement.spacedBy(20.u), Alignment.CenterVertically) {
            Big(name, 46, 40)
            if (!future) QuestionMarks(Modifier.size(82.u, 56.u).semantics { contentDescription = "nothing recorded" })
        }
        return
    }
    val row = @Composable {
        Row(Modifier.height(84.u), Arrangement.spacedBy(18.u), Alignment.CenterVertically) {
            Strip(sessions, files, Modifier.width((551 * total / maxOf(longest, 1.0)).coerceAtLeast(14.0).u).fillMaxHeight())
            Column { Big(name, 46, 40); Big(Times.length(total), 46, 40) }
        }
    }
    if (open == null) row() else Press("$name, ${Times.length(total)}", open) { row() }
}

/** Seven columns. A day's strip fills its column in proportion to the best day. */
@Composable
private fun Month(history: History, files: Files, act: HistoryActions) {
    val first = history.entries[0].day
    val blanks = (first.dayOfWeek.value - WeekFields.of(Locale.getDefault()).firstDayOfWeek.value + 7) % 7
    Column(verticalArrangement = Arrangement.spacedBy(10.u)) {
        Big(first.words("MMMM yyyy"), 46, 44)
        for (week in (List(blanks) { null } + history.entries).chunked(7)) Row {
            for (e in week) Column(Modifier.width(94.u)) {
                if (e == null) return@Column
                Big("${e.day.dayOfMonth}", 30, 32)
                Box(Modifier.height(58.u).padding(top = 2.u)) {
                    when (e.state) {
                        History.State.WORKED -> Press("${e.day.words("d MMMM")}, ${Times.length(e.total)}", { act.open(e.day) }) {
                            Strip(e.sessions, files, Modifier.width((94 * e.total / maxOf(history.longest, 1.0)).coerceAtLeast(8.0).u).fillMaxHeight())
                        }
                        History.State.EMPTY -> QuestionMarks(Modifier.size(41.u, 28.u).semantics { contentDescription = "nothing recorded" })
                        History.State.FUTURE -> {}
                    }
                }
            }
        }
    }
}

interface DayActions {
    fun tagName(s: Session): String?
    fun video(s: Session): Model.Video?
    fun share(s: Session): Boolean
    fun saveVideo(s: Session): Boolean
    fun retag(s: Session, tag: String?)
    fun delete(s: Session)
    /** To friends and groups. null without an account. */
    val send: ((Session) -> Unit)? get() = null
    fun back()
}

/** The sessions of one day, one below the other, and what can be done with each. */
@Composable
fun DayScreen(day: LocalDate, sessions: List<Session>, tags: List<Tag>, files: Files, act: DayActions) =
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper)) {
        CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
            Column(Modifier.offset(50.u, 72.u)) { for (part in listOf(day.words("EEE"), day.words("d MMM"))) Big(part, 190, 146, spacing = -0.02) }
            Box(Modifier.offset(56.u, 668.u)) { Link("back", act::back) }
            Column(Modifier.offset(500.u).width(644.u).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 62.u, bottom = 26.u)) {
                for (s in sessions) key(s.id) { SessionPart(s, tags, files, act) }
            }
        }
    }

@Composable
private fun SessionPart(s: Session, tags: List<Tag>, files: Files, act: DayActions) = Column(Modifier.padding(bottom = 34.u)) {
    var playing by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    var shared by remember { mutableStateOf<String?>(null) }
    val video = act.video(s)
    if (video == Model.Video.None) Box(Modifier.fillMaxWidth().height(84.u).background(Palette.ink))
    else Footage(picture(files.still(s.id), version = video), files.video(s.id), playing, { playing = false }, Modifier.fillMaxWidth().height(258.u))
    val words = listOfNotNull(Times.length(s.length), act.tagName(s)).joinToString(" of ")
    Big(words, minOf(80f, 640 / (words.length * 0.36f)), 68, Modifier.padding(top = 14.u), spacing = -0.015)
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(28.u)) {
        when (video) {
            is Model.Video.Ready -> {
                PlayWord(video.seconds, 24) { playing = !playing }
                Press("save video", { saved = if (act.saveVideo(s)) "saved" else "not saved" }) { Words(saved ?: "save video", 24) }
                Press("copy the video", { shared = if (act.share(s)) "copied" else "not copied" }) { Words(shared ?: "share", 24) }
                act.send?.let { send -> Press("friends", { send(s) }) { Words("friends", 24) } }
            }
            Model.Video.Making -> Words("making video", 24)
            Model.Video.Failed -> Words("video failed", 24)
            else -> {}
        }
        if (tags.isNotEmpty()) Press("tag", { tagging = !tagging }) { Words("tag", 24) }
        // Asks once, in place: the word changes and wants a second click.
        Press(if (deleting) "really delete" else "delete", { if (deleting) act.delete(s) else deleting = true }) { Words(if (deleting) "really delete" else "delete", 24) }
    }
    @OptIn(ExperimentalLayoutApi::class)
    if (tagging) FlowRow(Modifier.padding(start = 14.u, top = 6.u), Arrangement.spacedBy(34.u), Arrangement.spacedBy(8.u)) {
        tags.forEachIndexed { i, tag ->
            val on = s.tagID == tag.id
            Press(tag.name, { act.retag(s, if (on) null else tag.id) }, Modifier.penCircle(on, PenSize.SMALL, i), on) { Words(tag.name, 24) }
        }
    }
}

/** The app was closed or killed during a session. Carry on, or end it where it stopped. */
@Composable
fun LeftoverScreen(length: Double, tag: String?, carryOn: () -> Unit, end: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper)) {
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        val words = listOfNotNull(Times.length(length), tag).joinToString(" of ")
        Big(words, minOf(240f, 1090 / (words.length * 0.36f)), 200, Modifier.offset(54.u, 80.u), spacing = -0.015)
        Column(Modifier.align(Alignment.BottomStart).padding(start = 56.u, bottom = 48.u), Arrangement.spacedBy(14.u)) {
            Press("carry on", carryOn) { Big("carry on", 108, 100) }
            Press("end it", end) { Big("end it", 108, 100) }
        }
    }
}
