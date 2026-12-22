package proveit.android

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
import proveit.ui.*
import proveit.Words as Times

fun LocalDate.words(pattern: String) = format(DateTimeFormatter.ofPattern(pattern)).lowercase()

/** Reference: design/screens/phone-history.png. Month and all are in the same style. */
@Composable
fun HistoryScreen(model: Model) = Whole { f ->
    val period = model.period
    val history = History(model.sessions, period, model.offset, System.currentTimeMillis(), ZoneId.systemDefault(), WeekFields.of(Locale.getDefault()).firstDayOfWeek)
    Column(Modifier.fillMaxSize()) {
        BigLines(listOf(Times.length(history.total)), 150, f.width - 40.u, Modifier.padding(start = 24.u, top = f.top))
        Flow(38, 0, Modifier.padding(start = 40.u, end = 26.u, top = 34.u)) {
            Period.entries.forEachIndexed { i, p -> Pick(p.name.lowercase(), period == p, i) { model.period = p; model.offset = 0 } }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.u, bottom = 34.u + f.low)) {
            when (period) {
                Period.WEEK -> Column(verticalArrangement = Arrangement.spacedBy(10.u)) {
                    for (e in history.entries) DayRow(e.day.words("EEE"), e.sessions, e.total, 266 * e.total / maxOf(history.longest, 1.0), model.files, e.state == History.State.FUTURE) { model.open(e.day) }
                }
                Period.MONTH -> Month(history, model, f)
                Period.ALL -> Column(verticalArrangement = Arrangement.spacedBy(10.u)) {
                    val months = remember(model.sessions) { history.entries.groupBy { it.day.withDayOfMonth(1) }.toSortedMap(reverseOrder()) }
                    val longest = months.values.maxOf { m -> m.sumOf { it.total } }
                    for ((first, days) in months) {
                        val all = days.flatMap { it.sessions }; val total = days.sumOf { it.total }
                        // A strip has room for a few slices, so a busy month shows some of its sessions, spread evenly.
                        val some = if (all.size > 12) List(12) { all[it * all.size / 12] } else all
                        DayRow(first.words("MMM yy"), some, total, 250 * total / maxOf(longest, 1.0), model.files, false, null)
                    }
                }
            }
            if (period != Period.ALL) Row(Modifier.fillMaxWidth().padding(start = 26.u, end = 26.u, top = 20.u), Arrangement.SpaceBetween) {
                if (history.entries[0].day.toString() > (model.sessions.firstOrNull()?.day ?: "9999")) Link("earlier") { model.offset-- } else Spacer(Modifier)
                if (model.offset < 0) Link("later") { model.offset++ }
            }
        }
    }
}

/** One line: footage as wide as the time was long, and next to it the name and the time. */
@Composable
private fun DayRow(name: String, sessions: List<Session>, total: Double, wide: Double, files: Files, future: Boolean, open: (() -> Unit)?) {
    if (sessions.isEmpty()) return Row(Modifier.padding(start = 26.u).height(70.u), Arrangement.spacedBy(16.u), Alignment.CenterVertically) {
        Big(name, 38, 34)
        if (!future) QuestionMarks(Modifier.size(65.u, 44.u).semantics { contentDescription = "nothing recorded" })
    }
    val row = @Composable {
        Row(Modifier.height(70.u), Arrangement.spacedBy(14.u), Alignment.CenterVertically) {
            Strip(sessions, files, Modifier.width(wide.coerceAtLeast(10.0).u).fillMaxHeight())
            Column { Big(name, 38, 34); Big(Times.length(total), 38, 34) }
        }
    }
    if (open == null) row() else Press("$name, ${Times.length(total)}", open, Modifier.fillMaxWidth()) { row() }
}

/** One line per week. A day's strip fills its column in proportion to the best day. */
@Composable
private fun Month(history: History, model: Model, f: Frame) = Column(verticalArrangement = Arrangement.spacedBy(8.u)) {
    val first = history.entries[0].day; val cell = f.across / 7
    val blanks = (first.dayOfWeek.value - WeekFields.of(Locale.getDefault()).firstDayOfWeek.value + 7) % 7
    Big(first.words("MMMM yyyy"), 38, 44, Modifier.padding(start = 26.u, bottom = 6.u))
    for (week in (List(blanks) { null } + history.entries).chunked(7)) Row {
        for (e in week) {
            val inside = @Composable {
                Column(Modifier.width(cell.u)) {
                    if (e == null) return@Column
                    Big("${e.day.dayOfMonth}", 24, 28, Modifier.padding(start = 6.u))
                    Box(Modifier.height(48.u).padding(top = 2.u)) {
                        when (e.state) {
                            History.State.WORKED -> Strip(e.sessions, model.files, Modifier.width((cell * e.total / maxOf(history.longest, 1.0)).coerceAtLeast(6.0).u).fillMaxHeight())
                            History.State.EMPTY -> QuestionMarks(Modifier.padding(start = 6.u, top = 12.u).size(33.u, 22.u).semantics { contentDescription = "nothing recorded" })
                            History.State.FUTURE -> {}
                        }
                    }
                }
            }
            if (e?.state == History.State.WORKED) Press("${e.day.words("d MMMM")}, ${Times.length(e.total)}", { model.open(e.day) }) { inside() } else inside()
        }
    }
}

/** The sessions of one day, one below the other, and what can be done with each. */
@Composable
fun DayScreen(model: Model, day: LocalDate) = Whole { f ->
    val sessions = model.sessions.filter { it.day == day.toString() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = f.top, bottom = 34.u + f.low)) {
        Big(day.words("EEE d MMM"), 56, 56, Modifier.padding(start = 26.u, bottom = 14.u))
        for (s in sessions) key(s.id) { SessionPart(model, s, f) }
    }
}

@Composable
private fun SessionPart(model: Model, s: Session, f: Frame) = Column(Modifier.padding(bottom = 26.u)) {
    var tagging by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (model.video(s.id) == Video.None) Strip(listOf(s), model.files, Modifier.fillMaxWidth().height(70.u)) else Footage(model, s, Modifier.fillMaxWidth().height(300.u))
    BigLines(listOf(listOfNotNull(Times.length(s.length), model.tagName(s)).joinToString(" of ")), 72, f.width - 52.u, Modifier.padding(start = 26.u, top = 14.u))
    Flow(24, 0, Modifier.padding(horizontal = 26.u)) {
        SaveWord(model, s, 20)
        PageWord("share", 20) { model.go(Page.Card(s)) }
        if (model.tags.isNotEmpty()) PageWord("tag", 20) { tagging = !tagging }
        // Asks once, in place: the word changes and wants a second tap.
        PageWord(if (deleting) "really delete" else "delete", 20) { if (deleting) model.delete(s) else deleting = true }
    }
    if (tagging) Flow(34, 8, Modifier.padding(start = 40.u, end = 26.u, top = 6.u)) {
        model.tags.forEachIndexed { i, tag -> val on = s.tagID == tag.id; Pick(tag.name, on, i) { model.retag(s, if (on) null else tag.id) } }
    }
}
