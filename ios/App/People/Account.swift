import ProveitCore
import SwiftUI

/// Signing in, syncing, and everything between people. The rest of the app works
/// without it, and never waits for it.
@MainActor
@Observable
final class Account {
    private struct Saved: Codable { var address: URL; var token: String; var id: String }

    private(set) var me: Me?
    private(set) var feed = Feed()
    /// When `feed` arrived, to keep friends' clocks running on screen.
    private(set) var feedTime = Date.now
    var isSignedIn: Bool { saved != nil }

    private var saved: Saved?
    private let store: Store
    @ObservationIgnored private var syncing = false
    @ObservationIgnored private var again = false
    /// Called when syncing may have changed sessions or tags.
    @ObservationIgnored var changed: () -> Void = {}
    /// Called after signing out, in whatever way.
    @ObservationIgnored var signedOut: () -> Void = {}
    @ObservationIgnored let stills = NSCache<NSString, UIImage>()

    /// The server to use, unless another address is entered in settings.
    static let standardServer = Server.address(from: Bundle.main.object(forInfoDictionaryKey: "ProveitServer") as? String ?? "")

    init(store: Store, demo: Bool = false) {
        self.store = store
        guard !demo else { return }
        saved = Keychain.read("account").flatMap { try? JSONDecoder().decode(Saved.self, from: $0) }
        // Shown right away, also without a connection.
        me = load("me")
        feed = load("feed") ?? Feed()
    }

    private func load<T: Decodable>(_ key: String) -> T? {
        (try? store.note(key)).flatMap { $0 }.flatMap { try? JSONDecoder().decode(T.self, from: Data($0.utf8)) }
    }

    private func keep(_ key: String, _ value: (some Encodable)?) {
        let text = value.flatMap { try? JSONEncoder().encode($0) }.map { String(decoding: $0, as: UTF8.self) }
        try? store.setNote(key, text)
    }

    // MARK: server

    /// nil if none has been entered and the app came without one.
    var address: URL? {
        saved?.address ?? (try? store.note("server")).flatMap { $0 }.flatMap(URL.init) ?? Self.standardServer
    }

    /// Empty goes back to the standard one.
    func setAddress(_ text: String) -> Bool {
        if text.isEmpty { try? store.setNote("server", nil); return true }
        guard let url = Server.address(from: text) else { return false }
        try? store.setNote("server", url.absoluteString)
        return true
    }

    var server: Server? { saved.map { Server(address: $0.address, token: $0.token) } }

    /// Runs a request as the signed-in person. If the server says we are no longer
    /// signed in, believe it.
    @discardableResult
    func ask<T>(_ work: (Server) async throws -> T) async throws -> T {
        guard let server else { throw ServerError(status: 401, message: "sign in") }
        do { return try await work(server) } catch let error as ServerError {
            if error.isSignedOut { forget() }
            throw error
        }
    }

    // MARK: signing in and out

    func requestCode(_ email: String) async throws -> String {
        guard let address else { throw ServerError(status: 0, message: "no server") }
        return try await Server(address: address).requestCode(email: email)
    }

    func signIn(request: String, code: String) async throws {
        guard let address else { return }
        let got = try await Server(address: address).signIn(request: request, code: code)
        remember(Saved(address: address, token: got.token, id: got.record.id))
        try await loadMe()
        await sync()
    }

    private func remember(_ new: Saved?) {
        saved = new
        Keychain.write("account", new.flatMap { try? JSONEncoder().encode($0) })
    }

    /// Everything on the phone stays.
    func signOut() async {
        try? await ask { try await $0.call("DELETE", "/api/proveit/presence") }
        forget()
    }

    private func forget() {
        remember(nil)
        me = nil
        feed = Feed()
        stills.removeAllObjects()
        for key in ["me", "feed"] { try? store.setNote(key, nil) }
        signedOut()
    }

    func deleteAccount() async throws {
        try await ask { try await $0.call("DELETE", "/api/proveit/me") }
        forget()
    }

    /// Everything the server has about me, as a file.
    func export() async throws -> URL {
        let data = try await ask { try await $0.send("GET", "/api/proveit/export") }
        let file = URL.temporaryDirectory.appending(path: "proveit-export.json")
        try data.write(to: file)
        return file
    }

    // MARK: syncing

    /// When the app opens and after every change. Failing is normal: next time.
    func sync() async {
        guard let saved, let server else { return }
        if syncing { again = true; return }
        syncing = true
        defer {
            syncing = false
            if again { again = false; Task { await sync() } }
        }
        do {
            try await Syncer(store: store, remote: ServerRemote(server: server, owner: saved.id),
                             account: saved.address.absoluteString + "/" + saved.id).sync(now: .now)
            changed()
            // Keep the sign-in fresh. It lasts 90 days without use.
            let day = Date.now.formatted(.iso8601.year().month().day())
            if try store.note("refreshed") != day {
                let new = try await server.refresh()
                remember(Saved(address: saved.address, token: new.token, id: new.record.id))
                try store.setNote("refreshed", day)
            }
        } catch let error as ServerError {
            if error.isSignedOut { forget() }
        } catch {}
    }

    func loadMe() async throws {
        let new: Me = try await ask { try await $0.get("/api/proveit/me") }
        me = new
        keep("me", new)
    }

    func loadFeed() async throws {
        let new: Feed = try await ask { try await $0.get("/api/proveit/feed") }
        feedTime = .now
        if new != feed { feed = new; keep("feed", new) }
    }

    /// One request, then everything on screen is up to date.
    func act(_ method: String, _ path: String, _ body: [String: JSON] = [:]) async throws {
        try await ask { try await $0.call(method, "/api/proveit" + path, body) }
        try await loadFeed()
    }

    func change(_ body: [String: JSON]) async throws {
        try await ask { try await $0.call("POST", "/api/proveit/me", body) }
        try await loadMe()
    }

    func links(_ share: String) async throws -> Links {
        try await ask { try await $0.get("/api/proveit/shares/\(share)/links") }
    }

    /// Kept in memory only. Nothing of a friend's is saved on this phone.
    func still(_ share: String) async -> UIImage? {
        if let known = stills.object(forKey: share as NSString) { return known }
        guard let link = try? await links(share), let (data, _) = try? await URLSession(configuration: .ephemeral).data(from: link.still),
              let image = UIImage(data: data) else { return nil }
        stills.setObject(image, forKey: share as NSString)
        return image
    }

    // MARK: who is working

    /// Sent at the start, at pauses and on return, never waited for.
    func report(_ session: Session?, tag: String?, now: Date = .now) {
        guard me?.showsWorking == true else { return }
        Task {
            guard let session else {
                try? await ask { try await $0.call("DELETE", "/api/proveit/presence") }
                return
            }
            var body: [String: JSON] = ["running": .number(session.running(at: now).rounded()), "paused": .bool(session.isPaused), "tag": .string(tag ?? "")]
            if let end = session.timerEnd { body["left"] = .number(max(1, end.timeIntervalSince(now)).rounded()) }
            try? await ask { try await $0.call("PUT", "/api/proveit/presence", body) }
        }
    }

    #if DEBUG
    func pretend(_ me: Me?, _ feed: Feed) {
        saved = me.map { Saved(address: URL(string: "https://example.com")!, token: "", id: $0.id) }
        self.me = me
        self.feed = feed
    }
    #endif
}
