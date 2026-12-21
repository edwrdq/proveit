import Foundation

public enum Period: String, CaseIterable, Sendable {
    case week, month, all
}

/// What the history screen shows for one stretch of time.
public struct History: Sendable {
    public struct Entry: Identifiable, Sendable {
        public enum State: Sendable { case worked, empty, future }
        public let day: Day
        /// In the order they started.
        public let sessions: [Session]
        public let total: TimeInterval
        public let state: State
        public var id: String { day.text }
    }

    public let entries: [Entry]
    public let total: TimeInterval
    public var longest: TimeInterval { entries.map(\.total).max() ?? 0 }

    /// - Parameter offset: 0 is the current week or month, -1 the one before.
    ///   Ignored for `all`, which runs from the first session until today.
    public init(_ sessions: [Session], period: Period, offset: Int = 0, now: Date, calendar: Calendar) {
        let today = Day(now, calendar)
        let done = sessions.filter { !$0.isRunning }
        let byDay = Dictionary(grouping: done, by: \.day)

        let first: Day, last: Day
        switch period {
        case .week, .month:
            let unit: Calendar.Component = period == .week ? .weekOfYear : .month
            let within = calendar.date(byAdding: unit, value: offset, to: today.noon(calendar))!
            let span = calendar.dateInterval(of: unit, for: within)!
            first = Day(span.start, calendar)
            last = Day(span.end.addingTimeInterval(-1), calendar)
        case .all:
            first = byDay.keys.min().flatMap { Day($0) } ?? today
            last = max(today, byDay.keys.max().flatMap { Day($0) } ?? today)
        }

        var entries: [Entry] = []
        var day = first
        while day <= last {
            let list = (byDay[day.text] ?? []).sorted { $0.startedAt < $1.startedAt }
            entries.append(Entry(
                day: day, sessions: list,
                total: list.reduce(0) { $0 + $1.length },
                state: !list.isEmpty ? .worked : day > today ? .future : .empty))
            day = day.adding(1, calendar)
        }
        self.entries = entries
        total = entries.reduce(0) { $0 + $1.total }
    }
}
