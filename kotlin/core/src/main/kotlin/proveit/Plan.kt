package proveit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The same numbers as Defaults.swift. Change both. */
object Defaults {
    const val TIMER_MINUTES = 50
    const val POMODORO_WORK_MINUTES = 25
    const val POMODORO_BREAK_MINUTES = 5
    const val SECONDS_PER_FRAME = 5.0
    const val FRAMES_PER_SECOND = 30
    /** Keep filming during pomodoro breaks. Break time never counts either way. */
    const val FILMS_DURING_BREAKS = true
}

/** How a session runs: which mode, and its lengths in minutes. */
@Serializable
data class Plan(val mode: Mode, val workMinutes: Int, val breakMinutes: Int) {
    @Serializable
    enum class Mode {
        @SerialName("stopwatch") STOPWATCH,
        @SerialName("timer") TIMER,
        @SerialName("pomodoro") POMODORO,
    }

    internal val work get() = workMinutes * 60.0
    internal val rest get() = breakMinutes * 60.0

    companion object {
        val stopwatch = Plan(Mode.STOPWATCH, 0, 0)
        fun timer(minutes: Int = Defaults.TIMER_MINUTES) = Plan(Mode.TIMER, maxOf(1, minutes), 0)
        fun pomodoro(work: Int = Defaults.POMODORO_WORK_MINUTES, rest: Int = Defaults.POMODORO_BREAK_MINUTES) =
            Plan(Mode.POMODORO, maxOf(1, work), maxOf(1, rest))
    }
}
