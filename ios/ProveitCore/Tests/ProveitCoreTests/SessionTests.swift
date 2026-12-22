import Foundation
import Testing
@testable import ProveitCore

/// A clock the tests move by hand.
final class TestClock {
    var now: Date
    init(_ text: String = "2026-12-21T14:00:00Z") { now = ISO8601DateFormatter().date(from: text)! }
    func advance(minutes: Double = 0, seconds: Double = 0) { now += minutes * 60 + seconds }
}

func calendar(_ zone: String = "UTC", firstWeekday: Int = 2) -> Calendar {
    var c = Calendar(identifier: .gregorian)
    c.timeZone = TimeZone(identifier: zone)!
    c.firstWeekday = firstWeekday
    return c
}

struct Fixture {
    let clock = TestClock()
    let store = try! Store(path: ":memory:")
    var keeper: Keeper { Keeper(store: store, now: { [clock] in clock.now }, calendar: { calendar() }) }
}

struct SessionTests {
    let f = Fixture()

    @Test func stopwatchCountsUp() throws {
        let k = f.keeper
        _ = try k.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: 84)
        #expect(k.current!.reading(at: f.clock.now) == .init(shown: 5040, onBreak: false, countsDown: false))
        #expect(try k.end()!.length == 5040)
        #expect(k.current == nil)
    }

    @Test func pausedTimeDoesNotCount() throws {
        let k = f.keeper
        _ = try k.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: 10); try k.pause()
        f.clock.advance(minutes: 600) // as long as you like
        #expect(k.current!.counted(at: f.clock.now) == 600)
        #expect(k.current!.frameSlot(at: f.clock.now) == nil)
        try k.pause() // a second tap changes nothing
        try k.resume(); try k.resume()
        f.clock.advance(minutes: 5); try k.pause()
        f.clock.advance(minutes: 5)
        #expect(try k.end()!.length == 900)
    }

    @Test func timerEndsAtZeroEvenIfNobodyWasLooking() throws {
        let k = f.keeper
        let start = f.clock.now
        _ = try k.start(.timer(), tagID: nil)
        f.clock.advance(minutes: 10); try k.pause()
        #expect(k.current!.timerEnd == nil)
        f.clock.advance(minutes: 7); try k.resume()
        #expect(k.current!.timerEnd == start + 57 * 60)
        f.clock.advance(minutes: 39, seconds: 59)
        #expect(try k.tick() == nil)
        f.clock.advance(minutes: 200)
        let done = try #require(try k.tick())
        #expect(done.endedAt == start + 57 * 60)
        #expect(done.length == 3000)
    }

    @Test func pomodoroBreaksDoNotCount() throws {
        let k = f.keeper
        _ = try k.start(.pomodoro(), tagID: nil)
        f.clock.advance(minutes: 24)
        #expect(k.current!.reading(at: f.clock.now) == .init(shown: 60, onBreak: false, countsDown: true))
        f.clock.advance(minutes: 3)
        #expect(k.current!.reading(at: f.clock.now) == .init(shown: 180, onBreak: true, countsDown: true))
        #expect(k.current!.counted(at: f.clock.now) == 1500)
        #expect(k.current!.frameSlot(at: f.clock.now) == 324) // still filming
        f.clock.advance(minutes: 13) // 40 minutes in: 25 work, 5 break, 10 work
        #expect(try k.end()!.length == 35 * 60)
    }

    @Test func oneFrameEveryFiveSeconds() throws {
        let k = f.keeper
        _ = try k.start(.stopwatch, tagID: nil)
        var last = -1, frames = 0
        for _ in 0..<(84 * 60) {
            if let slot = k.current!.frameSlot(at: f.clock.now), slot > last { last = slot; frames += 1 }
            f.clock.advance(seconds: 1)
        }
        #expect(frames == 1008)
        #expect(frames / Defaults.framesPerSecond == 33) // 33.6, which the screen rounds to 34
    }

    @Test func countsForTheDayItStarted() throws {
        let clock = TestClock("2026-12-22T04:50:00Z") // 23:50 the day before in New York
        let k = Keeper(store: f.store, now: { clock.now }, calendar: { calendar("America/New_York") })
        _ = try k.start(.stopwatch, tagID: nil)
        clock.advance(minutes: 60)
        #expect(try k.end()!.day == "2026-12-21")
    }

    @Test func aClockSetBackNeverGivesNegativeTime() throws {
        let k = f.keeper
        _ = try k.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: -30)
        #expect(k.current!.running(at: f.clock.now) == 0)
        try k.pause(); try k.resume()
        #expect(try k.end()!.length == 0)
    }
}

struct RecoveryTests {
    let f = Fixture()

    @Test func nothingLeftOver() throws { #expect(try f.keeper.recover() == .nothing) }

    @Test func canEndAtTheLastMomentItRan() throws {
        let before = f.keeper
        _ = try before.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: 20); try before.tick()
        f.clock.advance(minutes: 90) // killed here, and nobody noticed
        let after = f.keeper
        #expect(try after.recover() == .interrupted(before.current!))
        #expect(try after.endWhereItStopped()!.length == 1200)
        #expect(try f.keeper.recover() == .nothing)
    }

    @Test func canCarryOn() throws {
        _ = try f.keeper.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: 30)
        let after = f.keeper
        _ = try after.recover()
        try after.carryOn()
        f.clock.advance(minutes: 10)
        #expect(try after.end()!.length == 2400)
    }

    @Test func aPauseSurvives() throws {
        let before = f.keeper
        _ = try before.start(.stopwatch, tagID: nil)
        f.clock.advance(minutes: 10); try before.pause()
        f.clock.advance(minutes: 50)
        let after = f.keeper
        _ = try after.recover()
        #expect(after.current!.isPaused)
        #expect(try after.endWhereItStopped()!.length == 600)
    }

    @Test func aTimerThatRanOutIsFinished() throws {
        _ = try f.keeper.start(.timer(), tagID: nil)
        f.clock.advance(minutes: 500)
        guard case .finished(let s) = try f.keeper.recover() else { Issue.record("not finished"); return }
        #expect(s.length == 3000)
    }
}

struct HistoryTests {
    // 2026-12-21 is a Monday.
    func session(_ start: String, minutes: Double) -> Session {
        let c = TestClock(start)
        var s = Session(tagID: nil, plan: .stopwatch, now: c.now, calendar: calendar())
        c.advance(minutes: minutes)
        s.end(at: c.now)
        return s
    }

    @Test func weekHasEmptyAndFutureDays() {
        let h = History([
            session("2026-12-21T09:00:00Z", minutes: 60),
            session("2026-12-21T07:00:00Z", minutes: 65),
            session("2026-12-23T09:00:00Z", minutes: 50),
            session("2026-12-20T09:00:00Z", minutes: 999), // last week
        ], period: .week, now: TestClock("2026-12-24T12:00:00Z").now, calendar: calendar())
        #expect(h.entries.map(\.total) == [7500, 0, 3000, 0, 0, 0, 0])
        #expect(h.entries.map(\.state) == [.worked, .empty, .worked, .empty, .future, .future, .future])
        #expect(h.total == 10500 && h.longest == 7500)
        #expect(h.entries[0].sessions.map(\.length) == [3900, 3600])
    }

    @Test func earlierPeriodsAndFirstDayOfTheWeek() {
        let now = TestClock("2026-12-24T12:00:00Z").now
        let last = History([], period: .week, offset: -1, now: now, calendar: calendar())
        #expect(last.entries.first!.day.text == "2026-12-14")
        #expect(last.entries.allSatisfy { $0.state == .empty })
        let us = History([], period: .week, now: now, calendar: calendar(firstWeekday: 1))
        #expect(us.entries.first!.day.text == "2026-12-20")
    }

    @Test func monthAndAll() {
        let list = [session("2026-10-30T09:00:00Z", minutes: 10), session("2026-12-02T09:00:00Z", minutes: 20)]
        let now = TestClock("2026-12-24T12:00:00Z").now
        let month = History(list, period: .month, now: now, calendar: calendar())
        #expect(month.entries.count == 31 && month.total == 1200)
        let feb = History(list, period: .month, offset: -10, now: now, calendar: calendar())
        #expect(feb.entries.count == 28)
        let all = History(list, period: .all, now: now, calendar: calendar())
        #expect(all.entries.count == 56 && all.total == 1800)
        #expect(History([], period: .all, now: now, calendar: calendar()).entries.count == 1)
    }

    @Test func daysSurviveClockChanges() {
        let c = calendar("America/New_York")
        #expect(Day("2026-03-07")!.adding(1, c).adding(1, c).text == "2026-03-09")
        #expect(Day("2026-10-31")!.adding(1, c).adding(1, c).text == "2026-11-02")
    }
}

struct WordsTests {
    @Test func lengths() {
        #expect([5040, 3000, 7200, 40, 0].map { Words.length($0) } == ["1h 24m", "50m", "2h", "40s", "0m"])
    }

    @Test func clockFace() {
        func face(_ t: Double, _ down: Bool) -> String {
            let c = Words.clock(.init(shown: t, onBreak: false, countsDown: down))
            return "\(c.hours):\(c.minutes)"
        }
        #expect(face(0, false) == "0:00" && face(5099, false) == "1:24" && face(46799, false) == "12:59")
        #expect(face(3000, true) == "0:50" && face(2999, true) == "0:50" && face(1, true) == "0:01" && face(0, true) == "0:00")
    }
}
