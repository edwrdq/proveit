import Foundation

/// One study or work session.
///
/// Nothing here ticks. Only moments are saved, and every duration is worked out
/// from them, so the time is right even after the app was suspended or killed.
public struct Session: Codable, Hashable, Identifiable, Sendable {
    public struct Pause: Codable, Hashable, Sendable {
        public var from: Date
        public var to: Date? // nil while still paused
    }

    public let id: String
    public var tagID: String?
    public var plan: Plan
    public let startedAt: Date
    /// The calendar day it counts for, such as "2026-12-21": the day it started,
    /// where the phone was then. Saved, so travelling does not move old sessions.
    public let day: String
    public var pauses: [Pause] = []
    public var endedAt: Date?
    /// The last moment the app is known to have been running this session.
    public var lastSeenAt: Date

    public init(id: String = newID(), tagID: String?, plan: Plan, now: Date, calendar: Calendar) {
        self.id = id
        self.tagID = tagID
        self.plan = plan
        startedAt = now
        day = Day(now, calendar).text
        lastSeenAt = now
    }

    public var isRunning: Bool { endedAt == nil }
    public var isPaused: Bool { isRunning && pauses.last.map { $0.to == nil } ?? false }

    // MARK: changes

    // mutating is a method that may change the struct, like a pointer receiver.
    mutating func pause(at now: Date) {
        guard isRunning, !isPaused else { return }
        pauses.append(Pause(from: max(now, startedAt), to: nil))
    }

    mutating func resume(at now: Date) {
        guard isPaused, let open = pauses.indices.last else { return }
        pauses[open].to = max(now, pauses[open].from)
    }

    mutating func end(at now: Date) {
        guard isRunning else { return }
        if isPaused { resume(at: now) }
        endedAt = max(now, startedAt)
    }

    // MARK: time

    /// Time since the start without the pauses. Pomodoro breaks are included,
    /// because the camera and the countdown keep going through them.
    public func running(at now: Date) -> TimeInterval {
        let end = max(startedAt, min(now, endedAt ?? now))
        let paused = pauses.reduce(0.0) { sum, pause in
            let from = min(pause.from, end), to = min(pause.to ?? end, end)
            return sum + max(0, to.timeIntervalSince(from))
        }
        return max(0, end.timeIntervalSince(startedAt) - paused)
    }

    /// The time I get credit for: no pauses, no breaks.
    public func counted(at now: Date) -> TimeInterval {
        let t = running(at: now)
        switch plan.mode {
        case .stopwatch:
            return t
        case .timer:
            return min(t, plan.work)
        case .pomodoro:
            let round = plan.work + plan.rest
            let rounds = (t / round).rounded(.down)
            return rounds * plan.work + min(t - rounds * round, plan.work)
        }
    }

    /// The counted time of a finished session.
    public var length: TimeInterval { counted(at: endedAt ?? lastSeenAt) }

    public struct Reading: Equatable, Sendable {
        /// What the clock shows: time so far for a stopwatch, time left otherwise.
        public var shown: TimeInterval
        public var onBreak: Bool
        public var countsDown: Bool
    }

    public func reading(at now: Date) -> Reading {
        let t = running(at: now)
        switch plan.mode {
        case .stopwatch:
            return Reading(shown: t, onBreak: false, countsDown: false)
        case .timer:
            return Reading(shown: max(0, plan.work - t), onBreak: false, countsDown: true)
        case .pomodoro:
            let into = t.truncatingRemainder(dividingBy: plan.work + plan.rest)
            let onBreak = into >= plan.work
            let left = onBreak ? plan.work + plan.rest - into : plan.work - into
            return Reading(shown: left, onBreak: onBreak, countsDown: true)
        }
    }

    /// When a timer reaches zero if it is left alone. nil for the other modes and
    /// while paused.
    public var timerEnd: Date? {
        guard plan.mode == .timer, isRunning, !isPaused else { return nil }
        let paused = pauses.reduce(0.0) { $0 + ($1.to ?? $1.from).timeIntervalSince($1.from) }
        return startedAt.addingTimeInterval(plan.work + paused)
    }

    // MARK: frames

    /// Frames are taken in slots of 5 seconds of running time. A frame is due
    /// when the current slot is a later one than the slot of the last frame.
    public func frameSlot(at now: Date) -> Int? {
        guard isRunning, !isPaused else { return nil }
        if !Defaults.filmsDuringBreaks, reading(at: now).onBreak { return nil }
        return Int(running(at: now) / Defaults.secondsPerFrame)
    }
}

/// A random ID made of 15 lowercase letters and digits: the format PocketBase
/// uses, so a record keeps one ID everywhere.
public func newID() -> String {
    let letters = Array("abcdefghijklmnopqrstuvwxyz0123456789")
    // SystemRandomNumberGenerator, the default, is cryptographically secure.
    return String((0..<15).map { _ in letters.randomElement()! })
}
