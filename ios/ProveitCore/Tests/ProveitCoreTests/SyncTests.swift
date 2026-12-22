import Foundation
import Testing
@testable import ProveitCore

/// A server in memory with its own clock. An actor is a class whose methods run
/// one at a time, as if a mutex were around them.
actor FakeServer: Remote {
    struct Row { var record: Store.Record; var updated: String }
    private var rows: [String: Row] = [:]
    private var tick = 0
    private(set) var pushes = 0
    var offline = false
    func set(offline: Bool) { self.offline = offline }

    private func stamp() -> String {
        tick += 1
        return String(format: "2026-12-21 14:%02d:%02d.%03dZ", tick / 60000, tick / 1000 % 60, tick % 1000)
    }

    func push(_ record: Store.Record) throws {
        if offline { throw ServerError(status: 0, message: "no connection") }
        pushes += 1
        rows[record.id] = Row(record: record, updated: stamp())
    }

    func pull(since: String?, page: Int) throws -> Pulled {
        if offline { throw ServerError(status: 0, message: "no connection") }
        let all = rows.values.filter { $0.updated >= since ?? "" }.sorted { $0.updated < $1.updated }
        let part = all.dropFirst((page - 1) * 2).prefix(2) // tiny pages, to test turning them
        return Pulled(records: part.map(\.record), last: part.last?.updated, more: all.count > page * 2)
    }
}

struct Phone {
    let store = try! Store(path: ":memory:")
    let clock: TestClock
    let server: FakeServer
    init(_ server: FakeServer, clock: String = "2026-12-21T14:00:00Z") { self.server = server; self.clock = TestClock(clock) }

    func sync(as account: String = "me") async throws { try await Syncer(store: store, remote: server, account: account).sync(now: clock.now) }

    func work(_ minutes: Double, tag: String? = nil) throws -> Session {
        let k = Keeper(store: store, now: { clock.now }, calendar: { calendar() })
        _ = try k.start(.stopwatch, tagID: tag)
        clock.advance(minutes: minutes)
        return try k.end()!
    }
}

struct SyncTests {
    let server = FakeServer()

    @Test func offlineWorkArrivesLater() async throws {
        let a = Phone(server), b = Phone(server)
        await server.set(offline: true)
        for _ in 0..<5 { _ = try a.work(10) }
        await #expect(throws: ServerError.self) { try await a.sync() }
        #expect(try a.store.sessions().count == 5) // nothing lost, nothing waiting
        await server.set(offline: false)
        try await a.sync(); try await b.sync()
        #expect(try b.store.sessions() == a.store.sessions())
        let before = await server.pushes
        try await a.sync(); try await b.sync()
        #expect(await server.pushes == before) // nothing is sent twice
    }

    @Test func theLastToReachTheServerWinsWhateverTheClocksSay() async throws {
        let a = Phone(server), b = Phone(server, clock: "2019-01-01T00:00:00Z")
        let chem = try #require(try a.store.addTag("chem", now: a.clock.now))
        try await a.sync(); try await b.sync()
        _ = try a.store.renameTag(chem.id, to: "from a", now: a.clock.now)
        _ = try b.store.renameTag(chem.id, to: "from b", now: b.clock.now)
        try await a.sync(); try await b.sync(); try await a.sync()
        #expect(try a.store.tags().map(\.name) == ["from b"])
        #expect(try b.store.tags().map(\.name) == ["from b"])
    }

    @Test func deletesArrive() async throws {
        let a = Phone(server), b = Phone(server)
        let s = try a.work(10)
        try await a.sync(); try await b.sync()
        try b.store.deleteSession(s.id, now: b.clock.now)
        try await b.sync(); try await a.sync()
        #expect(try a.store.sessions().isEmpty)
        #expect(try a.store.deletedSessions() == [s.id]) // so that its video can go
    }

    @Test func aRunningSessionWaitsUntilItIsOver() async throws {
        let a = Phone(server)
        let k = Keeper(store: a.store, now: { a.clock.now })
        _ = try k.start(.stopwatch, tagID: nil)
        try await a.sync()
        #expect(await server.pushes == 0)
        _ = try k.end()
        try await a.sync()
        #expect(await server.pushes == 1)
    }

    @Test func sameTagMadeTwiceBecomesOne() async throws {
        let a = Phone(server), b = Phone(server, clock: "2026-12-21T15:00:00Z")
        let first = try #require(try a.store.addTag("chem", now: a.clock.now))
        let second = try #require(try b.store.addTag("Chem", now: b.clock.now))
        _ = try b.work(10, tag: second.id)
        try await a.sync(); try await b.sync(); try await a.sync()
        for p in [a, b] {
            #expect(try p.store.tags().map(\.id) == [first.id])
            #expect(try p.store.sessions().map(\.tagID) == [first.id])
        }
    }

    @Test func anotherAccountGetsEverythingFromTheStart() async throws {
        let a = Phone(server)
        _ = try a.work(10)
        try await a.sync(as: "one")
        let other = FakeServer()
        try await Syncer(store: a.store, remote: other, account: "two").sync(now: a.clock.now)
        #expect(await other.pushes == 1)
    }

    @Test func overlapIsOneMinuteOfServerTime() {
        #expect(Syncer.overlap("2026-12-21 14:00:30.123Z") == "2026-12-21 13:59:30.123Z")
        #expect(Syncer.overlap("rubbish") == nil)
    }

    @Test func addressesAsPeopleTypeThem() {
        #expect(Server.address(from: " example.com/ ")?.absoluteString == "https://example.com")
        #expect(Server.address(from: "http://192.168.1.5:8090")?.absoluteString == "http://192.168.1.5:8090")
        #expect(Server.address(from: "") == nil && Server.address(from: "ftp://x") == nil && Server.address(from: "a b") == nil)
    }
}

/// Against a real server when one is given: scripts/test-core-server starts it.
@Suite(.enabled(if: ProcessInfo.processInfo.environment["PROVEIT_TEST_SERVER"] != nil))
struct RealServerTests {
    @Test func twoPhonesMeet() async throws {
        let env = ProcessInfo.processInfo.environment
        var server = Server(address: URL(string: env["PROVEIT_TEST_SERVER"]!)!, token: env["PROVEIT_TEST_TOKEN"])
        let me = try await server.refresh()
        server.token = me.token
        let remote = ServerRemote(server: server, owner: me.record.id)
        let a = try Store(path: ":memory:"), b = try Store(path: ":memory:"), now = Date()
        let tag = try #require(try a.addTag("chem \"quoted\" é", now: now))
        var s = Session(tagID: tag.id, plan: .pomodoro(), now: now, calendar: calendar())
        s.end(at: now + 600)
        try a.save(s, now: now)
        for store in [a, b] { try await Syncer(store: store, remote: remote, account: me.record.id).sync(now: now) }
        #expect(try b.tagName(tag.id) == "chem \"quoted\" é")
        #expect(try b.sessions().map(\.id) == [s.id] && b.sessions()[0].length == s.length)
        try b.deleteSession(s.id, now: now)
        for store in [b, a] { try await Syncer(store: store, remote: remote, account: me.record.id).sync(now: now) }
        #expect(try a.sessions().isEmpty)
    }
}
