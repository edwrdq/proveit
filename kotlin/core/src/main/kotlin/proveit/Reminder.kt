package proveit

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** When to be reminded to work. Weekdays as on the iPhone: 1 is Sunday, 7 is Saturday. None means no reminders. */
@Serializable
data class Reminder(val weekdays: Set<Int> = emptySet(), val hour: Int = 17, val minute: Int = 0) {
    /** The next wall clock times to remind, leaving out days with work. */
    fun next(count: Int, now: Long, worked: Set<String>, zone: ZoneId): List<LocalDateTime> {
        if (weekdays.isEmpty()) return emptyList()
        val here = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        val at = LocalTime.of(hour, minute)
        val first = if (here.toLocalTime() >= at) here.toLocalDate().plusDays(1) else here.toLocalDate()
        return generateSequence(first) { it.plusDays(1) }
            .filter { it.dayOfWeek.value % 7 + 1 in weekdays && it.toString() !in worked }
            .take(count).map { it.atTime(at) }.toList()
    }
}
