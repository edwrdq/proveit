import Foundation
import ProveitCore
import Testing
@testable import proveit

@MainActor
struct DeletedTests {
    @Test func aSessionDeletedOnAnotherDeviceLosesItsFiles() throws {
        let files = Files(root: URL.temporaryDirectory.appending(path: newID())), store = try Store(path: ":memory:")
        defer { try? FileManager.default.removeItem(at: files.root) }
        func add() throws -> String {
            var s = Session(tagID: nil, plan: .stopwatch, now: .now, calendar: .current)
            s.endedAt = s.startedAt + 60
            try store.save(s, now: .now)
            try FileManager.default.createDirectory(at: files.folder(s.id), withIntermediateDirectories: true)
            try Data("a video".utf8).write(to: files.video(s.id))
            return s.id
        }
        let gone = try add(), kept = try add()
        try files.prepare("unknown")
        let model = AppModel(files: files, store: store, demo: true)

        var record = try #require(try store.record(.session, gone))
        try store.markSynced(record)
        record.deleted = true
        try store.apply(fromServer: record)
        model.account.changed() // what a sync does when it is done

        #expect(!files.exists(files.folder(gone)))
        #expect(files.exists(files.video(kept)) && files.exists(files.folder("unknown")))
        #expect(model.sessions.map(\.id) == [kept])
    }
}
