import Foundation
import ProveitCore
import Testing
@testable import proveit

@MainActor
struct ActivityTests {
    @Test func liveActivityShowsTheRightClock() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let watch = Session(tagID: nil, plan: .stopwatch, now: start, calendar: .current)
        let up = Activities.state(watch, tag: "chem", now: start + 90)
        #expect(up.anchor == start && !up.countsDown && up.frozen == nil)
        let timer = Session(tagID: nil, plan: .timer(50), now: start, calendar: .current)
        #expect(Activities.state(timer, tag: nil, now: start + 90).anchor == start + 3000)
    }
}
