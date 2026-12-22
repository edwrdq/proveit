package proveit

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.test.*
import proveit.Keeper.Leftover

/** A clock the tests move by hand. */
class TestClock(text: String = "2026-12-21T14:00:00Z") {
    var now = at(text)
    fun advance(minutes: Int = 0, seconds: Int = 0) { now += (minutes * 60 + seconds) * 1000L }
}

val utc: ZoneId = ZoneId.of("UTC")
val newYork: ZoneId = ZoneId.of("America/New_York")
fun at(text: String) = Instant.parse(text).toEpochMilli()
fun memory() = Store(BundledSQLiteDriver(), ":memory:")

class Fixture {
    val clock = TestClock()
    val store = memory()
    val keeper get() = Keeper(store, { clock.now }, { utc })
}

class SessionTest {
    private val f = Fixture()

    @Test fun stopwatchCountsUp() {
        val k = f.keeper
        k.start(Plan.stopwatch, null)
        f.clock.advance(84)
        assertEquals(Session.Reading(5040.0, false, false), k.current!!.reading(f.clock.now))
        assertEquals(5040.0, k.end()!!.length)
        assertNull(k.current)
    }

    @Test fun pausedTimeDoesNotCount() {
        val k = f.keeper
        k.start(Plan.stopwatch, null)
        f.clock.advance(10); k.pause()
        f.clock.advance(600) // as long as you like
        assertEquals(600.0, k.current!!.counted(f.clock.now))
        assertNull(k.current!!.frameSlot(f.clock.now))
        k.pause() // a second tap changes nothing
        k.resume(); k.resume()
        f.clock.advance(5); k.pause()
        f.clock.advance(5)
        assertEquals(900.0, k.end()!!.length)
    }

    @Test fun timerEndsAtZeroEvenIfNobodyWasLooking() {
        val k = f.keeper
        val start = f.clock.now
        k.start(Plan.timer(), null)
        f.clock.advance(10); k.pause()
        assertNull(k.current!!.timerEnd)
        f.clock.advance(7); k.resume()
        assertEquals(start + 57 * 60_000, k.current!!.timerEnd)
        f.clock.advance(39, 59)
        assertNull(k.tick())
        f.clock.advance(200)
        val done = k.tick()!!
        assertEquals(start + 57 * 60_000, done.endedAt)
        assertEquals(3000.0, done.length)
    }

    @Test fun pomodoroBreaksDoNotCount() {
        val k = f.keeper
        k.start(Plan.pomodoro(), null)
        f.clock.advance(24)
        assertEquals(Session.Reading(60.0, false, true), k.current!!.reading(f.clock.now))
        f.clock.advance(3)
        assertEquals(Session.Reading(180.0, true, true), k.current!!.reading(f.clock.now))
        assertEquals(1500.0, k.current!!.counted(f.clock.now))
        assertEquals(324, k.current!!.frameSlot(f.clock.now)) // still filming
        f.clock.advance(13) // 40 minutes in: 25 work, 5 break, 10 work
        assertEquals(35 * 60.0, k.end()!!.length)
    }

    @Test fun oneFrameEveryFiveSeconds() {
        val k = f.keeper
        k.start(Plan.stopwatch, null)
        var last = -1
        var frames = 0
        repeat(84 * 60) {
            val slot = k.current!!.frameSlot(f.clock.now)!!
            if (slot > last) { last = slot; frames++ }
            f.clock.advance(seconds = 1)
        }
        assertEquals(1008, frames)
    }

    @Test fun countsForTheDayItStarted() {
        val clock = TestClock("2026-12-22T04:50:00Z") // 23:50 the day before in New York
        val k = Keeper(f.store, { clock.now }, { newYork })
        k.start(Plan.stopwatch, null)
        clock.advance(60)
        assertEquals("2026-12-21", k.end()!!.day)
    }

    @Test fun aClockSetBackNeverGivesNegativeTime() {
        val k = f.keeper
        k.start(Plan.stopwatch, null)
        f.clock.advance(-30)
        assertEquals(0.0, k.current!!.running(f.clock.now))
        k.pause(); k.resume()
        assertEquals(0.0, k.end()!!.length)
    }

    /** What the iPhone app writes, byte for byte. Both must read the other's records. */
    @Test fun readsAndWritesWhatTheIPhoneDoes() {
        val text = """{"day":"2026-12-21","endedAt":1797865200000,"id":"abcdefghij01234","lastSeenAt":1797865200000,""" +
            """"pauses":[{"from":1797862000000,"to":1797862060000}],"plan":{"breakMinutes":5,"mode":"pomodoro","workMinutes":25},""" +
            """"startedAt":1797861600000,"tagID":"tttttttttt01234"}"""
        val s = json.decodeFromString(Session.serializer(), text)
        assertEquals(50 * 60.0, s.length) // an hour less a minute of pause: 25, break, 25, break
        assertEquals(json.parseToJsonElement(text), json.encodeToJsonElement(Session.serializer(), s))
        val open = Session(null, Plan.stopwatch, f.clock.now, utc)
        val keys = json.parseToJsonElement(json.encodeToString(Session.serializer(), open)) as Map<*, *>
        assertEquals(setOf("id", "plan", "startedAt", "day", "pauses", "lastSeenAt"), keys.keys)
    }
}

class RecoveryTest {
    private val f = Fixture()

    @Test fun nothingLeftOver() = assertEquals(Leftover.Nothing, f.keeper.recover())

    @Test fun canEndAtTheLastMomentItRan() {
        val before = f.keeper
        before.start(Plan.stopwatch, null)
        f.clock.advance(20); before.tick()
        f.clock.advance(90) // killed here, and nobody noticed
        val after = f.keeper
        assertEquals(Leftover.Interrupted(before.current!!), after.recover())
        assertEquals(1200.0, after.endWhereItStopped()!!.length)
        assertEquals(Leftover.Nothing, f.keeper.recover())
    }

    @Test fun canCarryOn() {
        f.keeper.start(Plan.stopwatch, null)
        f.clock.advance(30)
        val after = f.keeper
        after.recover(); after.carryOn()
        f.clock.advance(10)
        assertEquals(2400.0, after.end()!!.length)
    }

    @Test fun aPauseSurvives() {
        val before = f.keeper
        before.start(Plan.stopwatch, null)
        f.clock.advance(10); before.pause()
        f.clock.advance(50)
        val after = f.keeper
        after.recover()
        assertTrue(after.current!!.isPaused)
        assertEquals(600.0, after.endWhereItStopped()!!.length)
    }

    @Test fun aTimerThatRanOutIsFinished() {
        f.keeper.start(Plan.timer(), null)
        f.clock.advance(500)
        assertEquals(3000.0, assertIs<Leftover.Finished>(f.keeper.recover()).session.length)
    }
}

class HistoryTest {
    // 2026-12-21 is a Monday.
    private fun session(start: String, minutes: Int) = Session(null, Plan.stopwatch, at(start), utc).let { it.ended(it.startedAt + minutes * 60_000L) }
    private fun history(list: List<Session>, period: Period, offset: Int = 0, first: DayOfWeek = DayOfWeek.MONDAY) =
        History(list, period, offset, at("2026-12-24T12:00:00Z"), utc, first)

    @Test fun weekHasEmptyAndFutureDays() {
        val h = history(listOf(
            session("2026-12-21T09:00:00Z", 60), session("2026-12-21T07:00:00Z", 65),
            session("2026-12-23T09:00:00Z", 50), session("2026-12-20T09:00:00Z", 999), // last week
        ), Period.WEEK)
        assertEquals(listOf(7500.0, 0.0, 3000.0, 0.0, 0.0, 0.0, 0.0), h.entries.map { it.total })
        assertEquals("WEWEFFF", h.entries.joinToString("") { it.state.name.take(1) })
        assertEquals(10500.0 to 7500.0, h.total to h.longest)
        assertEquals(listOf(3900.0, 3600.0), h.entries[0].sessions.map { it.length })
    }

    @Test fun earlierPeriodsAndFirstDayOfTheWeek() {
        val last = history(emptyList(), Period.WEEK, -1)
        assertEquals("2026-12-14", last.entries.first().day.toString())
        assertTrue(last.entries.all { it.state == History.State.EMPTY })
        assertEquals("2026-12-20", history(emptyList(), Period.WEEK, first = DayOfWeek.SUNDAY).entries.first().day.toString())
    }

    @Test fun monthAndAll() {
        val list = listOf(session("2026-10-30T09:00:00Z", 10), session("2026-12-02T09:00:00Z", 20))
        assertEquals(31 to 1200.0, history(list, Period.MONTH).let { it.entries.size to it.total })
        assertEquals(28, history(list, Period.MONTH, -10).entries.size)
        assertEquals(56 to 1800.0, history(list, Period.ALL).let { it.entries.size to it.total })
        assertEquals(1, history(emptyList(), Period.ALL).entries.size)
    }
}

class WordsTest {
    @Test fun lengths() = assertEquals(listOf("1h 24m", "50m", "2h", "40s", "0m"), listOf(5040.0, 3000.0, 7200.0, 40.0, 0.0).map(Words::length))

    @Test fun clockFace() {
        fun face(t: Double, down: Boolean) = Words.clock(Session.Reading(t, false, down)).let { "${it.first}:${it.second}" }
        assertEquals(listOf("0:00", "1:24", "12:59"), listOf(0.0, 5099.0, 46799.0).map { face(it, false) })
        assertEquals(listOf("0:50", "0:50", "0:01", "0:00"), listOf(3000.0, 2999.0, 1.0, 0.0).map { face(it, true) })
    }
}

class ReminderTest {
    private fun next(r: Reminder, count: Int, now: String, worked: Set<String> = emptySet(), zone: ZoneId = utc) =
        r.next(count, at(now), worked, zone).map { it.toString().drop(5) }

    @Test fun onlyThePickedDays() {
        val r = Reminder(setOf(2, 4, 6), 17, 30) // mon wed fri
        assertEquals(listOf("12-21T17:30", "12-23T17:30", "12-25T17:30", "12-28T17:30"), next(r, 4, "2026-12-21T12:00:00Z"))
        assertTrue(next(Reminder(), 4, "2026-12-21T12:00:00Z").isEmpty())
    }

    @Test fun notTodayOnceTheTimeHasPassed() {
        val r = Reminder((1..7).toSet())
        assertEquals(listOf("12-21T17:00"), next(r, 1, "2026-12-21T16:59:59Z"))
        assertEquals(listOf("12-22T17:00"), next(r, 1, "2026-12-21T17:00:00Z"))
    }

    @Test fun quietOnADayWithWork() {
        assertEquals(listOf("12-22T17:00", "12-23T17:00"), next(Reminder((1..7).toSet()), 2, "2026-12-21T12:00:00Z", setOf("2026-12-21")))
        assertEquals(listOf("12-28T17:00"), next(Reminder(setOf(2)), 1, "2026-12-21T12:00:00Z", setOf("2026-12-21")))
    }

    @Test fun todayIsWhereTheDeviceIs() =
        assertEquals(listOf("12-20T22:00"), next(Reminder(setOf(1), 22), 1, "2026-12-21T01:00:00Z", zone = newYork)) // still Sunday there

    @Test fun sameHourWhenTheClocksChange() =
        assertEquals(listOf("10-31T17:00", "11-01T17:00", "11-02T17:00"), next(Reminder((1..7).toSet()), 3, "2026-10-31T12:00:00Z", zone = newYork))
}
