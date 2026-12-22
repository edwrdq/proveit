import AVFoundation
import ProveitCore
import SwiftUI

/// Sends shared sessions to storage. iOS does the sending, also while the app is
/// asleep, and tries again after a lost connection. What is left to do is saved,
/// so a restart goes on where it was.
@MainActor
@Observable
final class Uploader: NSObject {
    struct Job: Codable, Equatable {
        var session: String
        var friends: [String], groups: [String]
        var length: Double, startedAt: Double, day: String, tag: String
        var share: String?
        var sent: Set<String> = [] // "video", "still"
        var error: String?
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
        jobs.removeAll { $0.session == session.id }
        jobs.append(Job(session: session.id, friends: friends, groups: groups, length: session.length,
                        startedAt: session.startedAt.timeIntervalSince1970 * 1000, day: session.day, tag: tag ?? ""))
        save()
        Task { await run(session.id) }
    }

    func cancel(_ session: String) {
        jobs.removeAll { $0.session == session }
        save()
    }

    /// What was waiting belongs to the account that is gone now.
    func cancelAll() {
        jobs = []
        save()
        background.getAllTasks { $0.forEach { $0.cancel() } }
    }

    /// At launch and whenever the app comes back.
    func resume() async {
        guard account.isSignedIn else { return }
        let running = Set(await background.allTasks.compactMap { $0.taskDescription?.split(separator: "/").first.map(String.init) })
        for job in jobs where !running.contains(job.session) { await run(job.session) }
    }

    private func small(_ session: String) -> URL { files.folder(session).appending(path: "share.mp4") }

    private func run(_ session: String) async {
        guard busy.insert(session).inserted else { return }
        defer { busy.remove(session) }
        guard let job = job(session) else { return }
        do {
            let video = small(session), still = files.folder(session).appending(path: "share.jpg")
            if !files.exists(video) {
                let source = files.video(session)
                try await Task.detached { try await Shrink.video(source, to: video) }.value
            }
            if !files.exists(still) { try Film.jpeg(Film.thumbnail(files.still(session), longest: 1200), to: still) }

            struct Slot: Decodable { let url: URL; let headers: [String: String] }
            struct Answer: Decodable { let id: String; let ready: Bool; let video: Slot?; let still: Slot? }
            let body: [String: JSON] = [
                "session": .string(session), "friends": .strings(job.friends), "groups": .strings(job.groups),
                "tag": .string(job.tag), "length": .number(job.length), "startedAt": .number(job.startedAt), "day": .string(job.day),
                "videoBytes": .number(size(video)), "stillBytes": .number(size(still)),
            ]
            let answer: Answer = try await account.ask { try $0.decode(try await $0.call("POST", "/api/proveit/shares", body)) }
            update(session) { $0.share = answer.id; $0.error = nil }
            if answer.ready { finish(session); return }
            for (part, slot, file) in [("video", answer.video, video), ("still", answer.still, still)] {
                guard let slot, job.sent.contains(part) == false else { continue }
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
            if !error.isOffline { update(session) { $0.error = error.message } }
        } catch {
            update(session) { $0.error = "could not prepare the video" }
        }
    }

    private func size(_ file: URL) -> Double {
        ((try? FileManager.default.attributesOfItem(atPath: file.path)[.size]) as? NSNumber)?.doubleValue ?? 0
    }

    private func confirm(_ session: String) async {
        guard let job = job(session), let share = job.share, job.sent.count == 2 else { return }
        do {
            try await account.ask { try await $0.call("POST", "/api/proveit/shares/\(share)/ready") }
            finish(session)
        } catch let error as ServerError where !error.isOffline {
            update(session) { $0.sent = [] } // not all there: send again next time
        } catch {}
    }

    private func finish(_ session: String) {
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
    /// 540 wide at about 1.5 Mbit/s: half a minute is some 6 MB.
    static func video(_ source: URL, to file: URL) async throws {
        let draft = file.deletingLastPathComponent().appending(path: "share-draft.mp4")
        try? FileManager.default.removeItem(at: draft)
        let asset = AVURLAsset(url: source)
        guard let track = try await asset.loadTracks(withMediaType: .video).first else { throw Film.Failure.badVideo }
        let size = try await track.load(.naturalSize), width = min(540, size.width)
        let height = (size.height * width / size.width / 2).rounded() * 2
        let reader = try AVAssetReader(asset: asset), writer = try AVAssetWriter(outputURL: draft, fileType: .mp4)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange])
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 1_500_000, AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel]])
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
