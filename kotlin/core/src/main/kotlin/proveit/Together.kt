package proveit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The room this device is in. Call [poll] every 2 seconds while [room] is not
 * null, which also tells the others that we are still there, and [due] often:
 * it says when to start. [later] runs something without waiting for it.
 */
class Together(private val account: Account, private val now: () -> Long = System::currentTimeMillis, private val later: (() -> Unit) -> Unit) {
    /** Set until the session ends, also while everybody works. */
    @Volatile var group: String? = null; private set
    @Volatile var room: Room? = null; private set
    /** When everybody starts, on this device's clock. */
    @Volatile var startsAt: Long? = null; private set
    var changed: () -> Unit = {}
    private var begun = false // somebody late: start now

    private fun path(group: String) = "/api/proveit/groups/$group/room"
    private fun body(plan: Plan): JsonObject = buildJsonObject { put("mode", plan.mode.name.lowercase()); put("work", plan.workMinutes); put("rest", plan.breakMinutes) }

    /** Opens a room, or sits down in the one there is. */
    fun join(group: String, plan: Plan) {
        val sent = now()
        val new: Room = account.ask { it.ask("POST", path(group), body(plan)) }
        synchronized(this) { this.group = group; startsAt = null; begun = false }
        take(group, new, sent)
    }

    fun change(plan: Plan) { val g = group ?: return; val sent = now(); take(g, account.ask { it.ask("PATCH", path(g), body(plan)) }, sent) }
    fun start() { val g = group ?: return; val sent = now(); take(g, account.ask { it.ask("POST", path(g) + "/start") }, sent) }

    /** Also when the session ends: a room is over when everybody left. */
    fun leave() {
        val g = synchronized(this) { val g = group ?: return; group = null; stop(); g }
        changed()
        later { runCatching { account.ask { it.send("DELETE", path(g)) } } }
    }

    private fun stop() { room = null; startsAt = null; begun = false }

    @Serializable private data class Answer(val room: Room? = null)

    fun poll() {
        val g = group ?: return
        if (room == null) return
        val sent = now()
        // Without an answer, keep what we know: the start may be near.
        val answer = try { account.ask { it.ask<Answer>("GET", path(g)) } } catch (e: ServerError) { if (e.status == 404 || e.isSignedOut) leave(); return }
        if (room == null || group != g) return // started or left meanwhile
        if (answer.room?.here == true) take(g, answer.room, sent) else leave()
    }

    private fun take(g: String, new: Room, sent: Long) {
        synchronized(this) {
            if (group != g) return
            room = new
            val startsIn = new.startsIn
            // A timer that has begun: in now, with what is left. A stopwatch the same.
            if (new.started && (new.left != null || (startsIn ?: 1.0) <= 0)) begun = true
            else if (startsIn == null) startsAt = null
            else {
                // The answer is as old as half the time it took.
                val t = now(); val at = t + startsIn.toLong() - (t - sent) / 2
                // The first answer counts, or the numbers would jump with the connection.
                val old = startsAt
                if (old == null || Math.abs(at - old) > 1500) startsAt = at
            }
        }
        changed()
    }

    /** What to start, once, at the right moment. */
    @Synchronized fun due(): Plan? {
        val r = room ?: return null; val at = startsAt; val t = now()
        // Long past: the computer was asleep. The next answer says what is left.
        if (!begun && (at == null || t < at || t > at + 3000)) return null
        stop()
        return r.plan
    }

    /** For pictures and tests. */
    fun pretend(group: String, room: Room, startsAt: Long? = null) { this.group = group; this.room = room; this.startsAt = startsAt }
}
