import Foundation

/// The half of the server that syncing needs. A protocol is an interface; types
/// say that they implement it. The tests put a pretend server behind it.
public protocol Remote: Sendable {
    func push(_ record: Store.Record) async throws
    /// Records the server received at or after `since`, oldest first.
    func pull(since: String?, page: Int) async throws -> Pulled
}

public struct Pulled: Sendable {
    public var records: [Store.Record]
    /// When the server received the last of them, in the server's own words.
    public var last: String?
    public var more: Bool

    public init(records: [Store.Record], last: String?, more: Bool) {
        self.records = records
        self.last = last
        self.more = more
    }
}

/// Brings the phone's copy and the server's together.
///
/// The rules, also in server/README.md: send first, then fetch. The last change
/// to reach the server wins. Deletes are changes. Fetching starts a minute before
/// the last record seen, by the server's clock, so nothing slips through while
/// two devices send at once.
public struct Syncer: Sendable {
    let store: Store
    let remote: Remote
    /// One cursor per account and server.
    let account: String

    public init(store: Store, remote: Remote, account: String) {
        self.store = store
        self.remote = remote
        self.account = account
    }

    public func sync(now: Date) async throws {
        if try store.note("sync.account") != account {
            // A new account or server has none of this phone's records yet.
            try store.transaction {
                try store.markAllUnsynced()
                try store.setNote("sync.cursor", nil)
                try store.setNote("sync.account", account)
            }
        }
        try await push()
        try await pull()
        try store.mergeTags(now: now)
        try await push()
    }

    private func push() async throws {
        for record in try store.unsynced() {
            // A running session changes every few seconds. It goes up once it is over.
            if record.kind == .session, !record.deleted, try store.session(record.id)?.isRunning == true { continue }
            try await remote.push(record)
            try store.markSynced(record)
        }
    }

    private func pull() async throws {
        let cursor = try store.note("sync.cursor")
        let since = cursor.flatMap(Self.overlap)
        var page = 1, newest = cursor
        while true {
            let got = try await remote.pull(since: since, page: page)
            try store.transaction { for r in got.records { try store.apply(fromServer: r) } }
            if let last = got.last, last > newest ?? "" { newest = last }
            guard got.more else { break }
            page += 1
        }
        // Only now, so that a lost connection halfway repeats instead of skipping.
        try store.setNote("sync.cursor", newest)
    }

    /// One minute earlier, in PocketBase's format: "2026-12-21 14:00:00.000Z".
    static func overlap(_ cursor: String) -> String? {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS'Z'"
        return f.date(from: cursor).map { f.string(from: $0.addingTimeInterval(-60)) }
    }
}

/// The real server.
public struct ServerRemote: Remote {
    let server: Server
    let owner: String
    private static let rows = "/api/collections/records/records"
    private static let pageSize = 200

    public init(server: Server, owner: String) {
        self.server = server
        self.owner = owner
    }

    public func push(_ r: Store.Record) async throws {
        // Built by hand, because the body is JSON already.
        let json = Data("""
            {"id":"\(r.id)","owner":"\(owner)","kind":"\(r.kind.rawValue)","deleted":\(r.deleted),\
            "changedAt":\(Int64(r.changedAt.timeIntervalSince1970 * 1000)),"body":
            """.utf8) + r.body + Data("}".utf8)
        do {
            try await server.send("PATCH", "\(Self.rows)/\(r.id)", json: json)
        } catch let error as ServerError where error.status == 404 {
            try await server.send("POST", Self.rows, json: json)
        }
    }

    public func pull(since: String?, page: Int) async throws -> Pulled {
        var query = URLComponents()
        query.queryItems = [
            .init(name: "sort", value: "updated,id"), .init(name: "perPage", value: "\(Self.pageSize)"),
            .init(name: "page", value: "\(page)"), .init(name: "skipTotal", value: "1"),
        ]
        if let since { query.queryItems!.append(.init(name: "filter", value: "updated>='\(since)'")) }
        let data = try await server.send("GET", "\(Self.rows)?\(query.percentEncodedQuery!)")
        // JSONSerialization keeps the body as it is, whatever fields a newer
        // version of some app has put in it.
        guard let top = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = top["items"] as? [[String: Any]] else { throw ServerError(status: 0, message: "not a proveit server") }
        let records = items.compactMap { item -> Store.Record? in
            guard let id = item["id"] as? String, let kind = (item["kind"] as? String).flatMap(Store.Kind.init),
                  let body = item["body"], JSONSerialization.isValidJSONObject(body),
                  let bytes = try? JSONSerialization.data(withJSONObject: body, options: .sortedKeys) else { return nil }
            let changed = (item["changedAt"] as? NSNumber)?.doubleValue ?? 0
            return Store.Record(kind: kind, id: id, body: bytes, changedAt: Date(timeIntervalSince1970: changed / 1000),
                                deleted: (item["deleted"] as? NSNumber)?.boolValue ?? false)
        }
        return Pulled(records: records, last: items.last?["updated"] as? String, more: items.count == Self.pageSize)
    }
}
