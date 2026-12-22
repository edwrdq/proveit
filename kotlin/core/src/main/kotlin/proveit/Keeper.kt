package proveit

import java.time.ZoneId

/**
 * Runs the current session and writes every change to the store at once, so
 * being killed loses nothing. The clock is passed in, so tests never wait.
 */
class Keeper(
    private val store: Store,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    var current: Session? = null
        private set

    /** What a launch finds left over from last time. */
    sealed interface Leftover {
        data object Nothing : Leftover
        /** A timer that reached zero while the app was gone. Already ended. */
        data class Finished(val session: Session) : Leftover
        /** Still going. Ask: [carryOn] or [endWhereItStopped]. */
        data class Interrupted(val session: Session) : Leftover
    }

    fun recover(): Leftover {
        // There should be one at most. If not, older ones end where they stopped.
        val open = store.sessions().filter { it.isRunning }
        val latest = open.lastOrNull() ?: return Leftover.Nothing
        for (old in open.dropLast(1)) store.save(old.ended(old.lastSeenAt), now())
        current = latest
        // Not tick(): that would move lastSeenAt to now and lose where it stopped.
        val end = latest.timerEnd
        if (end != null && end <= now()) finish(end)?.let { return Leftover.Finished(it) }
        return Leftover.Interrupted(latest)
    }

    /** The clock never stopped, so carrying on also counts the time in between. */
    fun carryOn() = change { it }
    fun endWhereItStopped(): Session? = current?.let { finish(it.lastSeenAt) }

    fun start(plan: Plan, tagID: String?): Session {
        if (current != null) end()
        return Session(tagID, plan, now(), zone()).also { store.save(it, now()); current = it }
    }

    fun pause() = change { it.paused(now()) }
    fun resume() = change { it.resumed(now()) }
    fun end(): Session? = finish(now())

    /** Call every few seconds. Gives back the session if it was a timer that is now over. */
    fun tick(): Session? {
        val end = current?.timerEnd
        if (end != null && end <= now()) return finish(end)
        change { it }
        return null
    }

    private fun change(edit: (Session) -> Session) {
        val new = edit(current ?: return).let { it.copy(lastSeenAt = maxOf(it.lastSeenAt, now())) }
        store.save(new, now())
        current = new
    }

    private fun finish(moment: Long): Session? {
        val done = current?.ended(moment)?.copy(lastSeenAt = moment) ?: return null
        store.save(done, now())
        current = null
        return done
    }
}
