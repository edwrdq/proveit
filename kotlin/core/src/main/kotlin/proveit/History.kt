package proveit

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class Period { WEEK, MONTH, ALL }

/**
 * What the history screen shows for one stretch of time.
 *
 * [offset] is 0 for the current week or month and -1 for the one before. ALL
 * ignores it, and runs from the first session until today.
 */
class History(sessions: List<Session>, period: Period, offset: Int = 0, now: Long, zone: ZoneId, firstWeekday: DayOfWeek) {
    enum class State { WORKED, EMPTY, FUTURE }

    /** Sessions are in the order they started. */
    data class Entry(val day: LocalDate, val sessions: List<Session>, val total: Double, val state: State)

    val entries: List<Entry>
    val total: Double
    val longest get() = entries.maxOfOrNull { it.total } ?: 0.0

    init {
        val today = dayOf(now, zone)
        val byDay = sessions.filter { !it.isRunning }.groupBy { it.day }
        val days = byDay.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
        val first: LocalDate
        val last: LocalDate
        when (period) {
            Period.WEEK -> {
                first = today.plusWeeks(offset.toLong()).with(TemporalAdjusters.previousOrSame(firstWeekday))
                last = first.plusDays(6)
            }
            Period.MONTH -> {
                first = today.plusMonths(offset.toLong()).withDayOfMonth(1)
                last = first.plusMonths(1).minusDays(1)
            }
            Period.ALL -> {
                first = days.minOrNull() ?: today
                last = maxOf(today, days.maxOrNull() ?: today)
            }
        }
        entries = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.map { day ->
            val list = byDay[day.toString()].orEmpty().sortedBy { it.startedAt }
            Entry(day, list, list.sumOf { it.length }, if (list.isNotEmpty()) State.WORKED else if (day > today) State.FUTURE else State.EMPTY)
        }.toList()
        total = entries.sumOf { it.total }
    }
}
