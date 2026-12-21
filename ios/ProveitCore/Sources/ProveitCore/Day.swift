import Foundation

/// A calendar day with no time zone, written like "2026-12-21". The text sorts
/// in date order.
public struct Day: Hashable, Comparable, Sendable {
    public let text: String

    public init(_ date: Date, _ calendar: Calendar) {
        let c = Day.gregorian(like: calendar).dateComponents([.year, .month, .day], from: date)
        text = String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
    }

    public init?(_ text: String) {
        let n = text.split(separator: "-").compactMap { Int($0) }
        guard n.count == 3, text.count == 10 else { return nil }
        self.text = text
    }

    /// Noon, because some places skip midnight when the clocks change.
    public func noon(_ calendar: Calendar) -> Date {
        let n = text.split(separator: "-").map { Int($0)! }
        return Day.gregorian(like: calendar)
            .date(from: DateComponents(year: n[0], month: n[1], day: n[2], hour: 12))!
    }

    public func adding(_ days: Int, _ calendar: Calendar) -> Day {
        Day(Day.gregorian(like: calendar).date(byAdding: .day, value: days, to: noon(calendar))!, calendar)
    }

    public static func < (a: Day, b: Day) -> Bool { a.text < b.text }

    /// Phones can be set to another calendar, such as the Buddhist one, where the
    /// year is 2569. Saved days always use the Gregorian one.
    private static func gregorian(like calendar: Calendar) -> Calendar {
        var g = Calendar(identifier: .gregorian)
        g.timeZone = calendar.timeZone
        return g
    }
}
