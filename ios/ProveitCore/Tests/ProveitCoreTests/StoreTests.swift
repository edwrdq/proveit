import Foundation
import Testing
@testable import ProveitCore

struct StoreTests {
    let f = Fixture()
    var now: Date { f.clock.now }

    @Test func tagsAddRenameDelete() throws {
        let chem = try #require(try f.store.addTag("  chem ", now: now))
        #expect(chem.name == "chem")
        #expect(try f.store.addTag("Chem", now: now)?.id == chem.id)
        #expect(try f.store.addTag(" \n ", now: now) == nil)
        f.clock.advance(seconds: 1)
        let essay = try #require(try f.store.addTag("essay", now: now))
        #expect(try !f.store.renameTag(essay.id, to: "CHEM", now: now))
        #expect(try f.store.renameTag(chem.id, to: "Chem", now: now))
        try f.store.deleteTag(chem.id, now: now)
        #expect(try f.store.tags().map(\.name) == ["essay"])
        #expect(try f.store.tagName(chem.id) == "Chem") // old sessions keep the name
    }

    @Test func renamingDoesNotReorderTags() throws {
        let a = try #require(try f.store.addTag("a", now: now))
        f.clock.advance(seconds: 1); try f.store.addTag("b", now: now)
        f.clock.advance(seconds: 1); _ = try f.store.renameTag(a.id, to: "z", now: now)
        #expect(try f.store.tags().map(\.name) == ["z", "b"])
    }

    @Test func survivesReopening() throws {
        let path = NSTemporaryDirectory() + newID() + ".db"
        defer { for x in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + x) } }
        var s = Session(tagID: "t", plan: .pomodoro(), now: now, calendar: calendar())
        s.pause(at: now + 60)
        try Store(path: path).save(s, now: now)
        #expect(try Store(path: path).sessions() == [s])
    }

    @Test func deletingLeavesAMarkerToSync() throws {
        let s = Session(tagID: nil, plan: .stopwatch, now: now, calendar: calendar())
        try f.store.save(s, now: now)
        for r in try f.store.unsynced() { try f.store.markSynced(r) }
        #expect(try f.store.unsynced().isEmpty)
        try f.store.deleteSession(s.id, now: now + 1)
        #expect(try f.store.sessions().isEmpty)
        #expect(try f.store.unsynced().map(\.deleted) == [true])
    }

    @Test func aChangeMadeWhileSendingIsSentAgain() throws {
        var s = Session(tagID: nil, plan: .stopwatch, now: now, calendar: calendar())
        try f.store.save(s, now: now)
        let sent = try #require(try f.store.unsynced().first)
        s.tagID = "other"
        try f.store.save(s, now: now) // same clock reading on purpose
        try f.store.markSynced(sent)
        #expect(try f.store.unsynced().count == 1)
    }

    @Test func aFailedTransactionChangesNothing() throws {
        struct Oops: Error {}
        #expect(throws: Oops.self) {
            try f.store.transaction { try f.store.addTag("x", now: now); throw Oops() }
        }
        #expect(try f.store.tags().isEmpty)
    }

    @Test func aYearOfSessionsLoadsFast() throws {
        try f.store.transaction {
            for i in 0..<1100 {
                var s = Session(tagID: nil, plan: .stopwatch, now: now - Double(i) * 28800, calendar: calendar())
                s.end(at: s.startedAt + 3000)
                try f.store.save(s, now: now)
            }
        }
        let start = Date()
        let h = History(try f.store.sessions(), period: .all, now: now, calendar: calendar())
        #expect(h.total == 1100 * 3000)
        #expect(Date().timeIntervalSince(start) < 1)
    }

    @Test func idsAreRandomAndFitPocketBase() {
        let ids = Set((0..<1000).map { _ in newID() })
        #expect(ids.count == 1000)
        #expect(ids.allSatisfy { $0.wholeMatch(of: /[a-z0-9]{15}/) != nil })
    }
}
