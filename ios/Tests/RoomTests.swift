import Foundation
import ProveitCore
import Testing
@testable import proveit

struct RoomTests {
    private func room(_ mode: String, _ work: Int, _ rest: Int, left: String = "null") throws -> Room {
        try JSONDecoder().decode(Room.self, from: Data("""
            {"id":"r","mode":"\(mode)","work":\(work),"rest":\(rest),"started":false,"startsIn":4980,"left":\(left),"here":true,"people":[{"id":"a","username":"ann"}]}
            """.utf8))
    }

    @Test func eachKindGivesItsPlan() throws {
        #expect(try room("stopwatch", 0, 0).plan == .stopwatch)
        #expect(try room("timer", 50, 0).plan == .timer(50))
        #expect(try room("pomodoro", 40, 7).plan == .pomodoro(40, 7))
        #expect(try room("timer", 1, 0).words == "1 minute")
    }

    @Test func somebodyLateGetsWhatIsLeft() throws {
        #expect(try room("timer", 50, 0, left: "1790").plan == .timer(30))
        #expect(try room("timer", 50, 0, left: "4").plan == .timer(1))
    }

    /// An older server, or a feed saved before there were rooms.
    @Test func aGroupWithoutARoomStillLoads() throws {
        let group = try JSONDecoder().decode(Feed.Group.self, from: Data(#"{"id":"g","name":"library","owner":"a","code":"c","members":[]}"#.utf8))
        #expect(group.room == nil)
    }
}
