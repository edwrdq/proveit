import Foundation

/// Runs the current session and writes every change to the store at once, so
/// being killed loses nothing.
///
/// The clock is passed in, so tests never wait.
public final class Keeper {
    private let store: Store
    private let now: () -> Date
    private let calendar: () -> Calendar

    public private(set) var current: Session?

    public init(store: Store, now: @escaping () -> Date = Date.init,
                calendar: @escaping () -> Calendar = { .current }) {
        self.store = store
        self.now = now
        self.calendar = calendar
    }

    /// What a launch finds left over from last time.
    public enum Leftover: Equatable {
        case nothing
        /// A timer that reached zero while the app was gone. Already ended.
        case finished(Session)
        /// Still going. Ask: `carryOn()` or `endWhereItStopped()`.
        case interrupted(Session)
    }

    public func recover() throws -> Leftover {
        // There should be one at most. If not, older ones end where they stopped.
        var open = try store.sessions().filter(\.isRunning)
        guard let latest = open.popLast() else { return .nothing }
        for var old in open {
            old.end(at: old.lastSeenAt)
            try store.save(old, now: now())
        }
        current = latest
        // Not tick(): that would move lastSeenAt to now and lose where it stopped.
        if let end = latest.timerEnd, end <= now(), let done = try finish(at: end) {
            return .finished(done)
        }
        return .interrupted(latest)
    }

    /// The clock never stopped, so carrying on also counts the time in between.
    public func carryOn() throws { try change { _ in } }

    public func endWhereItStopped() throws -> Session? {
        guard let last = current?.lastSeenAt else { return nil }
        return try finish(at: last)
    }

    public func start(_ plan: Plan, tagID: String?) throws -> Session {
        if current != nil { _ = try end() }
        let session = Session(tagID: tagID, plan: plan, now: now(), calendar: calendar())
        try store.save(session, now: now())
        current = session
        return session
    }

    public func pause() throws { try change { $0.pause(at: self.now()) } }
    public func resume() throws { try change { $0.resume(at: self.now()) } }

    public func end() throws -> Session? { try finish(at: now()) }

    /// Call every few seconds while the app is on screen, and when it leaves or
    /// returns. Gives back the session if it was a timer that is now over.
    @discardableResult
    public func tick() throws -> Session? {
        guard let session = current else { return nil }
        if let end = session.timerEnd, end <= now() { return try finish(at: end) }
        try change { _ in }
        return nil
    }

    private func change(_ edit: (inout Session) -> Void) throws {
        guard var session = current else { return }
        edit(&session)
        session.lastSeenAt = max(session.lastSeenAt, now())
        try store.save(session, now: now())
        current = session
    }

    private func finish(at moment: Date) throws -> Session? {
        guard var session = current else { return nil }
        session.end(at: moment)
        session.lastSeenAt = moment
        try store.save(session, now: now())
        current = nil
        return session
    }
}
