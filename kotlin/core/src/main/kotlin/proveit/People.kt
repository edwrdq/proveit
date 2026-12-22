package proveit

import kotlinx.serialization.Serializable

// The server's answers, as described in server/README.md.

@Serializable data class Person(val id: String, val username: String)

@Serializable
data class Me(
    val id: String, val username: String, val email: String, val code: String, val showsWorking: Boolean, val refusesNudges: Boolean,
    val usedBytes: Double, val totalBytes: Double, val blocked: List<Person>,
)

@Serializable
data class Feed(
    val friends: List<Person> = emptyList(), val asking: List<Person> = emptyList(), val asked: List<Person> = emptyList(),
    val groups: List<Group> = emptyList(), val working: List<Working> = emptyList(),
    val shares: List<Share> = emptyList(), val mine: List<Share> = emptyList(),
    val nudges: List<Nudge> = emptyList(), val kudos: List<Kudos> = emptyList(),
) {
    @Serializable data class Group(val id: String, val name: String, val owner: String, val code: String, val members: List<Person>, val room: Room? = null)

    /** Somebody's shared session. [session] is only there on my own. */
    @Serializable
    data class Share(
        val id: String, val by: Person, val session: String? = null, val startedAt: Double, val day: String, val length: Double, val tag: String,
        val ready: Boolean, val kudos: Int, val gaveKudos: Boolean, val friends: List<String>, val groups: List<String>,
    )

    @Serializable data class Working(val by: Person, val tag: String, val paused: Boolean, val running: Double)
    @Serializable data class Nudge(val id: String, val from: Person)
    @Serializable data class Kudos(val id: String, val from: Person, val share: String)

    fun share(id: String): Share? = shares.firstOrNull { it.id == id } ?: mine.firstOrNull { it.id == id }
}

/** People of a group who start at the same moment. All times are relative, so phones with wrong clocks still start together. */
@Serializable
data class Room(
    val id: String, val mode: Plan.Mode, val work: Int, val rest: Int, val started: Boolean,
    val startsIn: Double? = null, // milliseconds
    val left: Double? = null, // seconds, in a timer that has begun
    val here: Boolean, val people: List<Person>,
    /** Who has voice on, by id: "on" or "muted". */
    val voice: Map<String, String> = emptyMap(),
) {
    /** "50 minutes", "25 / 5" or "stopwatch". */
    val words get() = when (mode) {
        Plan.Mode.STOPWATCH -> "stopwatch"
        Plan.Mode.TIMER -> if (work == 1) "1 minute" else "$work minutes"
        Plan.Mode.POMODORO -> "$work / $rest"
    }

    /** Somebody late to a timer gets what is left of it, in whole minutes. */
    val plan get() = when (mode) {
        Plan.Mode.STOPWATCH -> Plan.stopwatch
        Plan.Mode.TIMER -> Plan.timer(left?.let { maxOf(1, Math.round(it / 60).toInt()) } ?: work)
        Plan.Mode.POMODORO -> Plan.pomodoro(work, rest)
    }
}

@Serializable data class Links(val video: String, val still: String)
