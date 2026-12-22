package proveit

import kotlin.math.ceil
import kotlin.math.floor

/** Times as the screens write them. */
object Words {
    /** "1h 24m", "50m", "2h", and "40s" for under a minute. */
    fun length(t: Double): String {
        val s = t.toInt(); val h = s / 3600; val m = s / 60 % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            m > 0 || s == 0 -> "${m}m"
            else -> "${s}s"
        }
    }

    /** Hours, and minutes in two digits. Counting down rounds up, so a timer shows 0:01 until it is over. */
    fun clock(reading: Session.Reading): Pair<String, String> {
        val minutes = (reading.shown / 60).let { if (reading.countsDown) ceil(it) else floor(it) }.toInt()
        return "${minutes / 60}" to "${minutes % 60}".padStart(2, '0')
    }
}
