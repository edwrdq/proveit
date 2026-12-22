import AVFoundation
import ProveitCore
import SwiftUI

/// Sends shared and backed up sessions to storage. iOS does the sending, also while the app is
/// asleep, and tries again after a lost connection. What is left to do is saved,
/// so a restart goes on where it was.
@MainActor
@Observable
final class Uploader: NSObject {
    struct Job: Codable, Equatable {
        var session: String
        var friends: [String]?, groups: [String]? // nil: only a backup
        var backup: Bool? // nil in jobs saved by older versions
        var length: Double, startedAt: Double, day: String, tag: String
        var share: String?
        var sent: Set<String> = [] // "video", "still"
        var error: String?
        /// The server knows the wishes above. They can change while files are on their way.
        var told: Bool?

        func wants(_ other: Job) -> Bool { friends == other.friends && groups == other.groups && backup == other.backup && tag == other.tag }
    }

    private(set) var jobs: [Job] = []
    @ObservationIgnored private let account: Account
    @ObservationIgnored private let files: Files
    @ObservationIgnored private let store: Store
    @ObservationIgnored private var busy: Set<String> = []
    /// Given by iOS when it wakes the app to say that uploads are done.
    @ObservationIgnored static var finishedWaking: (() -> Void)?

    static let identifier = "io.github.edwrdq.proveit.uploads"
    @ObservationIgnored private lazy var background: URLSession = {
        let c = URLSessionConfiguration.background(withIdentifier: Self.identifier)
        c.sessionSendsLaunchEvents = true
        c.timeoutIntervalForResource = 24 * 3600
        return URLSession(configuration: c, delegate: self, delegateQueue: .main)
    }()

    init(account: Account, files: Files, store: Store) {
        self.account = account
        self.files = files
        self.store = store
        super.init()
        backsUp = (try? store.note("backup")) == "yes"
        if let text = (try? store.note("uploads")).flatMap({ $0 }), let old = try? JSONDecoder().decode([Job].self, from: Data(text.utf8)) { jobs = old }
    }

    private func save() {
        try? store.setNote("uploads", (try? JSONEncoder().encode(jobs)).map { String(decoding: $0, as: UTF8.self) })
    }

    func job(_ session: String) -> Job? { jobs.first { $0.session == session } }

    private func update(_ session: String, _ change: (inout Job) -> Void) {
        guard let i = jobs.firstIndex(where: { $0.session == session }) else { return }
        change(&jobs[i])
        save()
    }

    func share(_ session: Session, tag: String?, friends: [String], groups: [String]) {
        want(session) {
            $0.friends = friends
            $0.groups = groups
            $0.tag = tag ?? ""
        }
        Task { await run(session.id) }
    }

    /// Adds a job, or changes the one there is.
    private func want(_ session: Session, _ change: (inout Job) -> Void) {
        if job(session.id) == nil {
            jobs.append(Job(session: session.id, length: session.length,
                            startedAt: session.startedAt.timeIntervalSince1970 * 1000, day: session.day, tag: ""))
        }
        update(session.id) {
            change(&$0)
            $0.told = false
            $0.error = nil
        }
    }

    /// For a session that is deleted.
    func cancel(_ session: String) {
        jobs.removeAll { $0.session == session }
        save()
        stop([session])
    }

    /// Unsharing. The backup, if there is one, goes on.
    func cancelSharing(_ session: String) {
        guard job(session)?.backup == true else { cancel(session); return }
        update(session) {
            $0.friends = nil
            $0.groups = nil
            $0.told = false
            $0.sent = []
        }
        stop([session])
    }

    private func stop(_ sessions: Set<String>) {
        background.getAllTasks { $0.filter { sessions.contains(String(($0.taskDescription ?? "").prefix { $0 != "/" })) }.forEach { $0.cancel() } }
    }

    /// What was waiting belongs to the account that is gone now.
    func cancelAll() {
        jobs = []
        save()
        // The next account decides about backup for itself.
        backsUp = false
        saved = nil
        problem = nil
        try? store.setNote("backup", nil)
        background.getAllTasks { $0.forEach { $0.cancel() } }
    }

    /// At launch and whenever the app comes back.
    func resume() async {
        guard account.isSignedIn else { return }
        let running = Set(await background.allTasks.compactMap { $0.taskDescription?.split(separator: "/").first.map(String.init) })
        for job in jobs where !running.contains(job.session) { await run(job.session) }
    }

    // MARK: backup

    /// Off until the person turns it on, on each phone and for each account.
    private(set) var backsUp = false
    /// What the server has: the id there for each session. nil until it has said so.
    private(set) var saved: [String: String]?
    /// Why backing up has stopped, such as "your space is full".
    private(set) var problem: String?
    /// How many are still to be fetched, while that goes on.
    private(set) var fetching: Int?
    @ObservationIgnored private var refused: Set<String> = []
    @ObservationIgnored private var sweeping = false
    @ObservationIgnored private var again = false

    private struct Backups: Decodable {
        struct Row: Decodable { let id: String; let session: String }
        let saved: [Row], refused: [String]
    }

    func loadBackups() async throws {
        let got: Backups = try await account.ask { try await $0.get("/api/proveit/backups") }
        saved = Dictionary(got.saved.map { ($0.session, $0.id) }) { a, _ in a }
        refused.formUnion(got.refused)
    }

    func setBackup(_ on: Bool) {
        backsUp = on
        problem = nil
        try? store.setNote("backup", on ? "yes" : nil)
        guard !on else { return }
        // What the server has stays there until it is deleted on purpose.
        let only = jobs.filter { $0.backup == true && $0.friends == nil }.map(\.session)
        jobs.removeAll { only.contains($0.session) }
        for i in jobs.indices where jobs[i].backup == true { jobs[i].backup = nil }
        save()
        stop(Set(only))
    }

    /// Sends every video that is not there yet, the newest first. Called when the
    /// app opens and when a video is made.
    func backUp(_ sessions: () -> [Session]) async {
        guard backsUp, account.isSignedIn else { return }
        if sweeping { again = true; return }
        sweeping = true
        defer { sweeping = false }
        problem = nil
        repeat {
            again = false
            do { try await loadBackups() } catch { return }
            for session in sessions().sorted(by: { $0.startedAt > $1.startedAt }) {
                guard backsUp else { return }
                guard saved?[session.id] == nil, !refused.contains(session.id), job(session.id)?.backup != true,
                      files.exists(files.video(session.id)) else { continue }
                want(session) { $0.backup = true }
                await run(session.id)
                // Full or offline: the others would fare no better now.
                if problem != nil { return }
                if let job = job(session.id), job.share == nil, job.error == nil, !busy.contains(session.id) { return }
            }
        } while again
    }

    /// Sessions whose video is on the server but not on this phone.
    func missing(_ sessions: [Session]) -> [Session] {
        sessions.filter { saved?[$0.id] != nil && !files.exists(files.video($0.id)) && !files.exists(files.frames($0.id)) }
    }

    /// Fetches those. If it is cut short, asking again fetches the rest.
    func bringBack(_ sessions: [Session]) async throws {
        guard fetching == nil else { return }
        defer { fetching = nil }
        for (i, session) in sessions.enumerated() {
            guard let id = saved?[session.id] else { continue }
            fetching = sessions.count - i
            let links = try await account.links(id)
            // The still first: a video that is there counts as done.
            for (link, place) in [(links.still, files.still(session.id)), (links.video, files.video(session.id))] {
                let (loaded, response) = try await URLSession.shared.download(from: link)
                defer { try? FileManager.default.removeItem(at: loaded) }
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw ServerError(status: 0, message: "did not work") }
                // Deleted here in the meantime.
                guard try store.session(session.id) != nil else { break }
                try FileManager.default.createDirectory(at: files.folder(session.id), withIntermediateDirectories: true)
                try? FileManager.default.removeItem(at: place)
                try FileManager.default.moveItem(at: loaded, to: place)
            }
        }
    }

    /// Turns backup off as well, or everything would be sent again.
    func deleteBackups() async throws {
        struct Answer: Decodable { let left: Int }
        setBackup(false)
        while true {
            let answer: Answer = try await account.ask { try $0.decode(try await $0.call("DELETE", "/api/proveit/backups")) }
            if answer.left == 0 { break }
        }
        try await loadBackups()
    }

    // MARK: sending

    private func small(_ session: String) -> URL { files.folder(session).appending(path: "share.mp4") }

    private func run(_ session: String) async {
        guard busy.insert(session).inserted else { return }
        defer { busy.remove(session) }
        while let job = job(session), await send(job) {}
    }

    /// True if the wishes changed meanwhile, so that it has to be done again.
    private func send(_ job: Job) async -> Bool {
        let session = job.session
        do {
            let video = small(session), still = files.folder(session).appending(path: "share.jpg")
            if !files.exists(video) {
                let source = files.video(session)
                try await Task.detached { try await Shrink.video(source, to: video) }.value
            }
            if !files.exists(still) { try Film.jpeg(Film.thumbnail(files.still(session), longest: 1200), to: still) }

            struct Slot: Decodable { let url: URL; let headers: [String: String] }
            struct Answer: Decodable { let id: String; let ready: Bool; let video: Slot?; let still: Slot? }
            var body: [String: JSON] = [
                "session": .string(session), "length": .number(job.length), "startedAt": .number(job.startedAt), "day": .string(job.day),
                "videoBytes": .number(size(video)), "stillBytes": .number(size(still)),
            ]
            if let friends = job.friends, let groups = job.groups {
                body["friends"] = .strings(friends)
                body["groups"] = .strings(groups)
                body["tag"] = .string(job.tag)
            }
            if job.backup == true { body["backup"] = .bool(true) }
            let answer: Answer = try await account.ask { try $0.decode(try await $0.call("POST", "/api/proveit/shares", body)) }
            let moving = Set(await background.allTasks.compactMap(\.taskDescription))
            guard let now = self.job(session) else { return false } // cancelled
            update(session) { $0.share = answer.id; $0.error = nil; $0.told = now.wants(job) }
            guard now.wants(job) else { return true }
            if answer.ready { finish(session); return false }
            for (part, slot, file) in [("video", answer.video, video), ("still", answer.still, still)] {
                guard let slot, !now.sent.contains(part), !moving.contains("\(session)/\(part)") else { continue }
                var request = URLRequest(url: slot.url)
                request.httpMethod = "PUT"
                request.setValue(slot.headers["Content-Type"], forHTTPHeaderField: "Content-Type")
                let task = background.uploadTask(with: request, fromFile: file)
                task.taskDescription = "\(session)/\(part)"
                task.resume()
            }
            await confirm(session)
        } catch let error as ServerError {
            // Offline is not an error, only later. Anything else needs the person.
            if !error.isOffline { failed(session, error.message, full: error.status == 507) }
        } catch {
            failed(session, "could not prepare the video", full: false)
        }
        return false
    }

    /// The share page shows what went wrong there. A backup has no page, so a full
    /// server shows in settings, and one bad video is left out until the next launch.
    private func failed(_ session: String, _ message: String, full: Bool) {
        guard let job = job(session) else { return }
        if job.backup == true {
            if full { problem = message } else { refused.insert(session) }
        }
        if job.friends == nil { jobs.removeAll { $0.session == session }; save() } else { update(session) { $0.error = message } }
    }

    private func size(_ file: URL) -> Double {
        ((try? FileManager.default.attributesOfItem(atPath: file.path)[.size]) as? NSNumber)?.doubleValue ?? 0
    }

    private func confirm(_ session: String) async {
        guard let job = job(session), let share = job.share, job.told == true, job.sent.count == 2 else { return }
        do {
            try await account.ask { try await $0.call("POST", "/api/proveit/shares/\(share)/ready") }
            // Somebody was picked in the meantime: that is still to be sent.
            if let now = self.job(session), !now.wants(job) { return }
            finish(session)
        } catch let error as ServerError where !error.isOffline {
            update(session) { $0.sent = [] } // not all there: send again next time
        } catch {}
    }

    private func finish(_ session: String) {
        if let job = job(session), job.backup == true { saved?[session] = job.share }
        jobs.removeAll { $0.session == session }
        save()
        try? FileManager.default.removeItem(at: small(session))
        try? FileManager.default.removeItem(at: files.folder(session).appending(path: "share.jpg"))
        Task { try? await account.loadFeed() }
    }

    fileprivate func done(_ task: String, ok: Bool) async {
        let parts = task.split(separator: "/").map(String.init)
        guard parts.count == 2 else { return }
        if ok { update(parts[0]) { $0.sent.insert(parts[1]) } }
        await confirm(parts[0])
    }
}

// The queue given above is the main one, so these arrive on the main thread.
extension Uploader: URLSessionTaskDelegate {
    nonisolated func urlSession(_: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let ok = error == nil && (task.response as? HTTPURLResponse)?.statusCode == 200
        let name = task.taskDescription ?? ""
        MainActor.assumeIsolated {
            // A few more seconds to tell the server, if iOS woke us for this.
            let work = UIApplication.shared.beginBackgroundTask()
            Task {
                await done(name, ok: ok)
                UIApplication.shared.endBackgroundTask(work)
            }
        }
    }

    nonisolated func urlSessionDidFinishEvents(forBackgroundURLSession _: URLSession) {
        MainActor.assumeIsolated {
            Self.finishedWaking?()
            Self.finishedWaking = nil
        }
    }
}

enum Shrink {
    /// The copy to send. Videos made by older versions are larger and get smaller first.
    static func video(_ source: URL, to file: URL) async throws {
        let draft = file.deletingLastPathComponent().appending(path: "share-draft.mp4")
        try? FileManager.default.removeItem(at: draft)
        let asset = AVURLAsset(url: source)
        guard let track = try await asset.loadTracks(withMediaType: .video).first else { throw Film.Failure.badVideo }
        let size = try await track.load(.naturalSize), width = min(540, size.width)
        if size.width <= 540 {
            try FileManager.default.copyItem(at: source, to: draft) // costs no space on Apple's file system
            _ = try FileManager.default.replaceItemAt(file, withItemAt: draft)
            return
        }
        let height = (size.height * width / size.width / 2).rounded() * 2
        let reader = try AVAssetReader(asset: asset), writer = try AVAssetWriter(outputURL: draft, fileType: .mp4)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange])
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: Film.bitRate, AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel]])
        writer.shouldOptimizeForNetworkUse = true
        reader.add(output)
        writer.add(input)
        guard reader.startReading(), writer.startWriting() else { throw writer.error ?? Film.Failure.cannotWrite }
        writer.startSession(atSourceTime: .zero)
        while let sample = output.copyNextSampleBuffer() {
            while !input.isReadyForMoreMediaData { try await Task.sleep(for: .milliseconds(5)) }
            guard input.append(sample) else { throw writer.error ?? Film.Failure.cannotWrite }
        }
        guard reader.status == .completed else { throw reader.error ?? Film.Failure.badVideo }
        input.markAsFinished()
        await writer.finishWriting()
        guard writer.status == .completed else { throw writer.error ?? Film.Failure.cannotWrite }
        _ = try FileManager.default.replaceItemAt(file, withItemAt: draft)
    }
}

/// Only UIKit's old style of app object hears that uploads finished.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_: UIApplication, handleEventsForBackgroundURLSession _: String, completionHandler: @escaping () -> Void) {
        Uploader.finishedWaking = completionHandler
    }
}
