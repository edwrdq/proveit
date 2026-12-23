import CSQLite
import Foundation

public struct StoreError: Error, CustomStringConvertible {
    public let description: String
}

/// The phone's copy of sessions and tags, in one SQLite file. It is the real
/// one: the app never waits for a server to read or write it.
///
/// Each record is a row holding JSON and what syncing needs: when it changed,
/// whether it was deleted, and whether the server has it yet. Deleted records
/// stay as markers, so the deletion can reach other devices.
///
/// A final class is a reference type that cannot be subclassed, like a *Store in
/// Go. @unchecked Sendable says we do our own locking; the lock below does it.
public final class Store: @unchecked Sendable {
    public enum Kind: String, Sendable { case session, tag }

    public struct Record: Equatable, Sendable {
        public var kind: Kind
        public var id: String
        public var body: Data
        public var changedAt: Date
        public var deleted: Bool
    }

    private let db: OpaquePointer
    private let lock = NSRecursiveLock()

    /// - Parameter path: a file, or ":memory:" in tests.
    public init(path: String) throws {
        var handle: OpaquePointer?
        let code = sqlite3_open_v2(
            path, &handle, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil)
        guard code == SQLITE_OK, let handle else {
            throw StoreError(description: "cannot open \(path): code \(code)")
        }
        db = handle
        // WAL survives the app being killed in the middle of a write.
        try run("PRAGMA journal_mode = WAL")
        try run("""
            CREATE TABLE IF NOT EXISTS records (
                kind TEXT NOT NULL,
                id TEXT NOT NULL,
                body BLOB NOT NULL,
                changed_at REAL NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0,
                unsynced INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (kind, id)
            ) WITHOUT ROWID
            """)
        try run("CREATE TABLE IF NOT EXISTS notes (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID")
    }

    deinit { sqlite3_close_v2(db) }

    // MARK: sessions
    // A record this version cannot read, made by a newer app, is left alone.

    public func sessions() throws -> [Session] {
        try all(.session).compactMap { try? decode(Session.self, $0) }.sorted { $0.startedAt < $1.startedAt }
    }

    public func session(_ id: String) throws -> Session? {
        try live(.session, id).map { try decode(Session.self, $0) }
    }

    public func save(_ session: Session, now: Date) throws {
        try put(.session, session.id, session, now)
    }

    public func deleteSession(_ id: String, now: Date) throws {
        try markDeleted(.session, id, now)
    }

    /// The IDs of sessions deleted here or on another device.
    public func deletedSessions() throws -> Set<String> {
        Set(try query("SELECT id FROM records WHERE kind = 'session' AND deleted = 1", []) { $0.text(0) })
    }

    // MARK: tags

    /// Tags that can be picked, oldest first.
    public func tags() throws -> [Tag] {
        try all(.tag).compactMap { try? decode(Tag.self, $0) }
            .sorted { ($0.createdAt, $0.id) < ($1.createdAt, $1.id) }
    }

    /// The tag's name, also after it was deleted, so old sessions keep theirs.
    public func tagName(_ id: String?) throws -> String? {
        guard let id else { return nil }
        return try record(.tag, id).map { try decode(Tag.self, $0.body).name }
    }

    /// Adds a tag, or returns the one that already has this name in any case.
    /// nil if the name is blank.
    @discardableResult
    public func addTag(_ name: String, now: Date) throws -> Tag? {
        guard let name = Tag.clean(name) else { return nil }
        return try transaction {
            if let existing = try tag(named: name) { return existing }
            let tag = Tag(name: name, now: now)
            try put(.tag, tag.id, tag, now)
            return tag
        }
    }

    /// false if the name is blank or another tag has it.
    public func renameTag(_ id: String, to name: String, now: Date) throws -> Bool {
        guard let name = Tag.clean(name) else { return false }
        return try transaction {
            if let other = try tag(named: name), other.id != id { return false }
            guard let data = try live(.tag, id) else { return false }
            var tag = try decode(Tag.self, data)
            tag.name = name
            try put(.tag, id, tag, now)
            return true
        }
    }

    public func deleteTag(_ id: String, now: Date) throws {
        try markDeleted(.tag, id, now)
    }

    private func tag(named name: String) throws -> Tag? {
        try tags().first { $0.name.lowercased() == name.lowercased() }
    }

    // MARK: small values, such as the last choices

    public func note(_ key: String) throws -> String? {
        try query("SELECT value FROM notes WHERE key = ?", [.text(key)]) { $0.text(0) }.first
    }

    public func setNote(_ key: String, _ value: String?) throws {
        if let value {
            try run("INSERT INTO notes VALUES (?, ?) ON CONFLICT DO UPDATE SET value = excluded.value",
                    [.text(key), .text(value)])
        } else {
            try run("DELETE FROM notes WHERE key = ?", [.text(key)])
        }
    }

    // MARK: syncing

    /// What the server has not seen yet, oldest change first.
    public func unsynced() throws -> [Record] {
        try records("WHERE unsynced = 1 ORDER BY changed_at, id")
    }

    /// Call when the server has accepted exactly this version. If it changed again
    /// in the meantime it stays unsynced.
    public func markSynced(_ r: Record) throws {
        try run("""
            UPDATE records SET unsynced = 0
            WHERE kind = ? AND id = ? AND changed_at = ? AND deleted = ? AND body = ?
            """,
            [.text(r.kind.rawValue), .text(r.id), .real(r.changedAt.timeIntervalSince1970),
             .int(r.deleted ? 1 : 0), .blob(r.body)])
    }

    /// Takes a version from the server. A local change the server has not seen is
    /// kept: it is about to be sent and will be the last to arrive.
    public func apply(fromServer r: Record) throws {
        try run("""
            INSERT INTO records (kind, id, body, changed_at, deleted, unsynced) VALUES (?, ?, ?, ?, ?, 0)
            ON CONFLICT DO UPDATE SET body = excluded.body, changed_at = excluded.changed_at,
                deleted = excluded.deleted
            WHERE records.unsynced = 0
            """,
            [.text(r.kind.rawValue), .text(r.id), .blob(r.body),
             .real(r.changedAt.timeIntervalSince1970), .int(r.deleted ? 1 : 0)])
    }

    /// Two devices can each make a tag called "chem" before they meet. The older
    /// one stays, and sessions of the other move over. Every device picks the same.
    public func mergeTags(now: Date) throws {
        try transaction {
            var kept: [String: String] = [:], moved: [String: String] = [:]
            for tag in try tags() { // oldest first
                let name = tag.name.lowercased()
                if let first = kept[name] { moved[tag.id] = first } else { kept[name] = tag.id }
            }
            guard !moved.isEmpty else { return }
            for var session in try sessions() {
                guard let old = session.tagID, let new = moved[old] else { continue }
                session.tagID = new
                try save(session, now: now)
            }
            for id in moved.keys { try deleteTag(id, now: now) }
        }
    }

    /// Everything goes up again, for example after signing in to another server.
    public func markAllUnsynced() throws { try run("UPDATE records SET unsynced = 1") }

    public func record(_ kind: Kind, _ id: String) throws -> Record? {
        try records("WHERE kind = ? AND id = ?", [.text(kind.rawValue), .text(id)]).first
    }

    /// All or nothing. Throwing inside undoes everything.
    public func transaction<T>(_ body: () throws -> T) throws -> T {
        lock.lock()
        defer { lock.unlock() }
        let nested = sqlite3_get_autocommit(db) == 0
        if nested { return try body() }
        try run("BEGIN IMMEDIATE")
        do {
            let value = try body()
            try run("COMMIT")
            return value
        } catch {
            try? run("ROLLBACK")
            throw error
        }
    }

    // MARK: SQL

    private func all(_ kind: Kind) throws -> [Data] {
        try query("SELECT body FROM records WHERE kind = ? AND deleted = 0", [.text(kind.rawValue)]) { $0.data(0) }
    }

    private func live(_ kind: Kind, _ id: String) throws -> Data? {
        try record(kind, id).flatMap { $0.deleted ? nil : $0.body }
    }

    private func records(_ rest: String, _ values: [Value] = []) throws -> [Record] {
        try query("SELECT kind, id, body, changed_at, deleted FROM records \(rest)", values) {
            Record(kind: Kind(rawValue: $0.text(0))!, id: $0.text(1), body: $0.data(2),
                   changedAt: Date(timeIntervalSince1970: $0.real(3)), deleted: $0.int(4) != 0)
        }
    }

    private func put(_ kind: Kind, _ id: String, _ value: some Encodable, _ now: Date) throws {
        try run("""
            INSERT INTO records (kind, id, body, changed_at) VALUES (?, ?, ?, ?)
            ON CONFLICT DO UPDATE SET body = excluded.body, changed_at = excluded.changed_at,
                deleted = 0, unsynced = 1
            """,
            [.text(kind.rawValue), .text(id), .blob(try Coding.encoder.encode(value)),
             .real(now.timeIntervalSince1970)])
    }

    private func markDeleted(_ kind: Kind, _ id: String, _ now: Date) throws {
        try run("UPDATE records SET deleted = 1, unsynced = 1, changed_at = ? WHERE kind = ? AND id = ? AND deleted = 0",
                [.real(now.timeIntervalSince1970), .text(kind.rawValue), .text(id)])
    }

    private func decode<T: Decodable>(_ type: T.Type, _ data: Data) throws -> T {
        try Coding.decoder.decode(type, from: data)
    }

    private enum Value { case text(String), blob(Data), real(Double), int(Int) }

    private struct Row {
        let s: OpaquePointer
        func text(_ i: Int32) -> String { String(cString: sqlite3_column_text(s, i)) }
        func real(_ i: Int32) -> Double { sqlite3_column_double(s, i) }
        func int(_ i: Int32) -> Int { Int(sqlite3_column_int64(s, i)) }
        func data(_ i: Int32) -> Data {
            guard let p = sqlite3_column_blob(s, i) else { return Data() }
            return Data(bytes: p, count: Int(sqlite3_column_bytes(s, i)))
        }
    }

    private func run(_ sql: String, _ values: [Value] = []) throws {
        _ = try query(sql, values) { _ in }
    }

    private func query<T>(_ sql: String, _ values: [Value], _ read: (Row) throws -> T) throws -> [T] {
        lock.lock()
        defer { lock.unlock() }
        var handle: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &handle, nil) == SQLITE_OK, let s = handle else { throw failure() }
        defer { sqlite3_finalize(s) }

        // Tells SQLite to copy the bytes, since ours are gone after the call.
        let copy = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        for (n, value) in values.enumerated() {
            let i = Int32(n + 1)
            let code = switch value {
            case .text(let v): sqlite3_bind_text(s, i, v, -1, copy)
            case .blob(let v): v.withUnsafeBytes { sqlite3_bind_blob(s, i, $0.baseAddress, Int32($0.count), copy) }
            case .real(let v): sqlite3_bind_double(s, i, v)
            case .int(let v): sqlite3_bind_int64(s, i, Int64(v))
            }
            guard code == SQLITE_OK else { throw failure() }
        }

        var rows: [T] = []
        while true {
            switch sqlite3_step(s) {
            case SQLITE_ROW: rows.append(try read(Row(s: s)))
            case SQLITE_DONE: return rows
            default: throw failure()
            }
        }
    }

    private func failure() -> StoreError { StoreError(description: String(cString: sqlite3_errmsg(db))) }
}

/// Dates are milliseconds since 1970 in JSON, which every language can read.
enum Coding {
    static var encoder: JSONEncoder {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .custom { date, encoder in
            var c = encoder.singleValueContainer()
            try c.encode(Int64((date.timeIntervalSince1970 * 1000).rounded()))
        }
        e.outputFormatting = .sortedKeys
        return e
    }

    static var decoder: JSONDecoder {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .millisecondsSince1970
        return d
    }
}
