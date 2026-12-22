import Foundation

/// When to be reminded to work: some days of the week, at one time.
public struct Reminder: Codable, Equatable, Sendable {
    /// As in Calendar: 1 is Sunday, 7 is Saturday. None means no reminders.
    public var weekdays: Set<Int> = []
    public var hour = 17
    public var minute = 0

    public init(weekdays: Set<Int> = [], hour: Int = 17, minute: Int = 0) {
        self.weekdays = weekdays
        self.hour = hour
        self.minute = minute
    }

    /// The next moments to remind, as wall clock times, so that they stay at the
    /// same hour when the clocks change or the phone travels. A day somebody has
    /// already worked on is left out.
    public func next(_ count: Int, after now: Date, worked: Set<String>, calendar: Calendar) -> [DateComponents] {
        guard !weekdays.isEmpty else { return [] }
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = calendar.timeZone
        let time = gregorian.dateComponents([.hour, .minute], from: now)
        let passed = (time.hour!, time.minute!) >= (hour, minute)
        var day = Day(now, calendar), found: [DateComponents] = []
        if passed { day = day.adding(1, calendar) }
        while found.count < count {
            let date = gregorian.dateComponents([.year, .month, .day, .weekday], from: day.noon(calendar))
            if weekdays.contains(date.weekday!), !worked.contains(day.text) {
                found.append(DateComponents(calendar: Calendar(identifier: .gregorian), year: date.year, month: date.month,
                                            day: date.day, hour: hour, minute: minute))
            }
            day = day.adding(1, calendar)
        }
        return found
    }
}
