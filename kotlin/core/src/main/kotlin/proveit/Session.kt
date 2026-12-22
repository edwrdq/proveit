package proveit

import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor
import kotlinx.serialization.Serializable

/**
 * One study or work session.
 *
 * Nothing here ticks. Only moments are saved, in milliseconds since 1970, and
 * every duration is worked out from them, in seconds. So the time is right even
 * after the app was asleep or killed. A session never changes: the functions
 * that change something give back a new one.
 */
@Serializable
data class Session(
    val id: String,
    val tagID: String? = null,
    val plan: Plan,
    val startedAt: Long,
    /** The day it counts for: the day it started, where the device was then. */
    val day: String,
    val pauses: List<Pause> = emptyList(),
    val endedAt: Long? = null,
    /** The last moment the app is known to have been running this session. */
    val lastSeenAt: Long,
) {
    @Serializable
    data class Pause(val from: Long, val to: Long? = null) // null while still paused

    constructor(tagID: String?, plan: Plan, now: Long, zone: ZoneId) :
        this(newID(), tagID, plan, now, dayOf(now, zone).toString(), lastSeenAt = now)

    val isRunning get() = endedAt == null
    val isPaused get() = isRunning && pauses.lastOrNull()?.let { it.to == null } ?: false

    // changes

    internal fun paused(now: Long) =
        if (!isRunning || isPaused) this else copy(pauses = pauses + Pause(maxOf(now, startedAt)))

    internal fun resumed(now: Long) =
        if (!isPaused) this else pauses.last().let { copy(pauses = pauses.dropLast(1) + it.copy(to = maxOf(now, it.from))) }

    internal fun ended(now: Long) = if (!isRunning) this else resumed(now).copy(endedAt = maxOf(now, startedAt))

    // time

    /** Time since the start without the pauses. Pomodoro breaks are included. */
    fun running(now: Long): Double {
        val end = maxOf(startedAt, minOf(now, endedAt ?: now))
        val paused = pauses.sumOf { maxOf(0, minOf(it.to ?: end, end) - minOf(it.from, end)) }
        return maxOf(0, end - startedAt - paused) / 1000.0
    }

    /** The time one gets credit for: no pauses, no breaks. */
    fun counted(now: Long): Double {
        val t = running(now)
        return when (plan.mode) {
            Plan.Mode.STOPWATCH -> t
            Plan.Mode.TIMER -> minOf(t, plan.work)
            Plan.Mode.POMODORO -> {
                val round = plan.work + plan.rest
                val rounds = floor(t / round)
                rounds * plan.work + minOf(t - rounds * round, plan.work)
            }
        }
    }

    /** The counted time of a finished session. */
    val length get() = counted(endedAt ?: lastSeenAt)

    /** What the clock shows: time so far for a stopwatch, time left otherwise. */
    data class Reading(val shown: Double, val onBreak: Boolean, val countsDown: Boolean)

    fun reading(now: Long): Reading {
        val t = running(now)
        return when (plan.mode) {
            Plan.Mode.STOPWATCH -> Reading(t, onBreak = false, countsDown = false)
            Plan.Mode.TIMER -> Reading(maxOf(0.0, plan.work - t), onBreak = false, countsDown = true)
            Plan.Mode.POMODORO -> {
                val into = t % (plan.work + plan.rest)
                val onBreak = into >= plan.work
                Reading(if (onBreak) plan.work + plan.rest - into else plan.work - into, onBreak, countsDown = true)
            }
        }
    }

    /** When a timer reaches zero if left alone. null for other modes and while paused. */
    val timerEnd: Long?
        get() = if (plan.mode != Plan.Mode.TIMER || !isRunning || isPaused) null
        else startedAt + plan.workMinutes * 60_000L + pauses.sumOf { (it.to ?: it.from) - it.from }

    /** Frames are taken in slots of 5 seconds of running time. One is due when the slot is a later one than the last frame's. */
    fun frameSlot(now: Long): Int? {
        if (!isRunning || isPaused) return null
        @Suppress("KotlinConstantConditions")
        if (!Defaults.FILMS_DURING_BREAKS && reading(now).onBreak) return null
        return (running(now) / Defaults.SECONDS_PER_FRAME).toInt()
    }
}

internal fun dayOf(now: Long, zone: ZoneId): java.time.LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

private val random = SecureRandom()
private const val LETTERS = "abcdefghijklmnopqrstuvwxyz0123456789"

/** 15 random lowercase letters and digits: the format PocketBase uses, so a record keeps one ID everywhere. */
fun newID() = String(CharArray(15) { LETTERS[random.nextInt(LETTERS.length)] })
