import Foundation
import Testing
@testable import ProveitCore

struct ReminderTests {
    // 2026-12-21 is a Monday.
    func next(_ r: Reminder, _ count: Int, _ now: String, worked: Set<String> = [], zone: String = "UTC") -> [String] {
        r.next(count, after: TestClock(now).now, worked: worked, calendar: calendar(zone))
            .map { String(format: "%02d-%02d %02d:%02d", $0.month!, $0.day!, $0.hour!, $0.minute!) }
    }

    @Test func onlyThePickedDays() {
        let r = Reminder(weekdays: [2, 4, 6], hour: 17, minute: 30) // mon wed fri
        #expect(next(r, 4, "2026-12-21T12:00:00Z") == ["12-21 17:30", "12-23 17:30", "12-25 17:30", "12-28 17:30"])
        #expect(next(Reminder(), 4, "2026-12-21T12:00:00Z").isEmpty)
    }

    @Test func notTodayOnceTheTimeHasPassed() {
        let r = Reminder(weekdays: Set(1...7), hour: 17)
        #expect(next(r, 1, "2026-12-21T16:59:59Z") == ["12-21 17:00"])
        #expect(next(r, 1, "2026-12-21T17:00:00Z") == ["12-22 17:00"])
    }

    @Test func quietOnADayWithWork() {
        let r = Reminder(weekdays: Set(1...7), hour: 17)
        #expect(next(r, 2, "2026-12-21T12:00:00Z", worked: ["2026-12-21"]) == ["12-22 17:00", "12-23 17:00"])
        #expect(next(Reminder(weekdays: [2], hour: 17), 1, "2026-12-21T12:00:00Z", worked: ["2026-12-21"]) == ["12-28 17:00"])
    }

    @Test func todayIsWhereThePhoneIs() {
        // Still Sunday evening in New York.
        #expect(next(Reminder(weekdays: [1], hour: 22), 1, "2026-12-21T01:00:00Z", zone: "America/New_York") == ["12-20 22:00"])
    }

    @Test func sameHourWhenTheClocksChange() {
        let r = Reminder(weekdays: Set(1...7), hour: 17)
        #expect(next(r, 3, "2026-10-31T12:00:00Z", zone: "America/New_York") == ["10-31 17:00", "11-01 17:00", "11-02 17:00"])
    }
}
