import AVFoundation
import ProveitCore
import SwiftUI
import UserNotifications

/// The state of the app and everything that can happen to it. Screens read it
/// and call its methods.
///
/// @Observable makes SwiftUI redraw exactly the views that read a property when
/// that property changes.
@MainActor
@Observable
final class AppModel {
    enum Stage: Equatable {
        case home, recording
        case leftover(Session)
        case finished(Session)
    }

    private(set) var stage: Stage = .home
    var path: [Page] = []
    private(set) var tags: [Tag] = []
    private(set) var sessions: [Session] = []
    private(set) var choice = Choice()

    // What the recording screen shows. Set only when it changes, so the screen
    // is redrawn about once a minute and not twice a second.
    private(set) var face = Face()

    struct Face: Equatable {
        var hours = "0", minutes = "00"
        var paused = false, onBreak = false
    }

    let files: Files
    let store: Store
    let camera = Camera()
    let maker: Maker
    // Not part of what screens observe.
    @ObservationIgnored private let keeper: Keeper
    @ObservationIgnored private var ticker: Timer?
    @ObservationIgnored private var lastSlot = -1
    @ObservationIgnored private var lastSave = Date.distantPast
    @ObservationIgnored private var askedSlot: (slot: Int, at: Date)?

    static func launch() -> AppModel {
        #if DEBUG
        if let demo = Demo.requested { return demo.model() }
        #endif
        do {
            let files = Files.standard
            try FileManager.default.createDirectory(at: files.root, withIntermediateDirectories: true)
            let model = AppModel(files: files, store: try Store(path: files.database.path))
            model.recover()
            return model
        } catch {
            // Without its database the app can do nothing useful, and going on
            // could overwrite what is there.
            fatalError("cannot open the database: \(error)")
        }
    }

    init(files: Files, store: Store) {
        self.files = files
        self.store = store
        keeper = Keeper(store: store)
        maker = Maker(files: files)
        if let saved = try? store.note("choice"), let choice = try? JSONDecoder().decode(Choice.self, from: Data(saved.utf8)) {
            self.choice = choice
        }
        reload()
    }

    func reload() {
        tags = attempt { try store.tags() } ?? tags
        sessions = attempt { try store.sessions().filter { !$0.isRunning } } ?? sessions
        if !tags.contains(where: { $0.id == choice.tagID }) { choice.tagID = nil }
    }

    /// Saving can only fail when the phone is full or its storage is broken. The
    /// app carries on with what it has in memory.
    @discardableResult
    private func attempt<T>(_ work: () throws -> T) -> T? {
        do { return try work() } catch {
            Diagnostics.note("error \(error)")
            return nil
        }
    }

    // MARK: choosing

    struct Choice: Codable, Equatable {
        var mode = Plan.Mode.stopwatch
        var tagID: String?
        var timer = Defaults.timerMinutes
        var work = Defaults.pomodoroWorkMinutes
        var rest = Defaults.pomodoroBreakMinutes

        var plan: Plan {
            switch mode {
            case .stopwatch: .stopwatch
            case .timer: .timer(timer)
            case .pomodoro: .pomodoro(work, rest)
            }
        }
    }

    func choose(_ change: (inout Choice) -> Void) {
        change(&choice)
        choice.timer = min(max(choice.timer, 1), 999)
        choice.work = min(max(choice.work, 1), 999)
        choice.rest = min(max(choice.rest, 1), 999)
        if let data = try? JSONEncoder().encode(choice) {
            attempt { try store.setNote("choice", String(decoding: data, as: UTF8.self)) }
        }
    }

    func addTag(_ name: String) {
        guard let tag = attempt({ try store.addTag(name, now: .now) }) ?? nil else { return }
        reload()
        choose { $0.tagID = tag.id }
    }

    func renameTag(_ id: String, to name: String) {
        attempt { try store.renameTag(id, to: name, now: .now) }
        reload()
    }

    func deleteTag(_ id: String) {
        attempt { try store.deleteTag(id, now: .now) }
        reload()
    }

    func tagName(_ session: Session) -> String? { attempt { try store.tagName(session.tagID) } ?? nil }

    // MARK: a session

    /// Without the camera a session still runs. It just has no video.
    func start() async {
        _ = await Camera.allowed()
        if choice.mode == .timer {
            // Asked here, where the reason is obvious. Refusing is fine.
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
        }
        guard let session = attempt({ try keeper.start(choice.plan, tagID: choice.tagID) }) else { return }
        attempt { try files.prepare(session.id) }
        Diagnostics.note("start \(session.id) \(session.plan.mode)")
        lastSlot = -1
        enterRecording()
    }

    private func enterRecording() {
        path = []
        camera.start()
        refresh()
        stage = .recording
        syncActivity()
        ticker?.invalidate()
        ticker = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            // Timers fire on the main thread; this tells the compiler so.
            MainActor.assumeIsolated { self?.tick() }
        }
        ticker?.tolerance = 0.1 // lets the phone group wake-ups
    }

    private func tick() {
        guard let session = keeper.current else { return }
        let now = Date.now
        if let end = session.timerEnd, end <= now {
            if let done = attempt({ try keeper.tick() }) ?? nil { finish(done) }
            return
        }
        // Every few seconds, note that we are alive.
        if now.timeIntervalSince(lastSave) >= 5 {
            lastSave = now
            attempt { try keeper.tick() }
        }
        filmIfDue(session, now)
        refresh()
    }

    private func filmIfDue(_ session: Session, _ now: Date) {
        guard UIApplication.shared.applicationState != .background,
              let slot = session.frameSlot(at: now), slot > lastSlot else { return }
        // Ask once per slot, and again after 2 seconds if nothing came back.
        if let asked = askedSlot, asked.slot == slot, now.timeIntervalSince(asked.at) < 2 { return }
        askedSlot = (slot, now)
        let id = session.id
        camera.save(to: files.frame(id, slot: slot)) { [weak self] saved in
            // Back from the camera's queue to the main thread.
            Task { @MainActor in
                guard let self, saved, self.keeper.current?.id == id else { return }
                self.lastSlot = max(self.lastSlot, slot)
                if slot % 12 == 0 { Diagnostics.note("frame \(slot)") } // once a minute
            }
        }
    }

    private func refresh() {
        guard let session = keeper.current else { return }
        let reading = session.reading(at: .now)
        let clock = Words.clock(reading)
        let new = Face(hours: clock.hours, minutes: clock.minutes, paused: session.isPaused, onBreak: reading.onBreak)
        if new != face { face = new }
    }

    var currentTag: String? { keeper.current.flatMap(tagName) }

    func togglePause() {
        guard let session = keeper.current else { return }
        attempt { try session.isPaused ? keeper.resume() : keeper.pause() }
        Diagnostics.note(session.isPaused ? "resume" : "pause")
        refresh()
        syncActivity()
    }

    func end() {
        if let done = attempt({ try keeper.end() }) ?? nil { finish(done) }
    }

    private func finish(_ session: Session) {
        ticker?.invalidate()
        ticker = nil
        camera.stop()
        Activities.end()
        cancelNotification()
        Diagnostics.note("""
            end \(session.id) counted \(Int(session.length))s \
            ran \(Int(session.running(at: session.endedAt!)))s frames \(files.frameList(session.id).count)
            """)
        reload()
        stage = .finished(session)
        maker.make(session.id)
    }

    /// From the finished screen to history, as `done` does.
    func done() {
        path = [.history]
        stage = .home
    }

    // MARK: launching, leaving and returning

    private func recover() {
        switch attempt({ try keeper.recover() }) ?? .nothing {
        case .nothing:
            Activities.end()
        case .finished(let session):
            finish(session)
        case .interrupted(let session):
            Diagnostics.note("found \(session.id) still running")
            stage = .leftover(session)
        }
        // Videos that were still being made when the app was killed.
        for session in sessions where files.exists(files.frames(session.id)) { maker.make(session.id) }
    }

    func carryOn() {
        guard let session = keeper.current else { return }
        attempt { try keeper.carryOn() }
        attempt { try files.prepare(session.id) }
        lastSlot = files.lastSlot(session.id)
        enterRecording()
    }

    func endLeftover() {
        if let done = attempt({ try keeper.endWhereItStopped() }) ?? nil { finish(done) }
    }

    func phaseChanged(_ phase: ScenePhase) {
        guard stage == .recording, let session = keeper.current else { return }
        Diagnostics.note("app \(phase)")
        switch phase {
        case .active:
            cancelNotification()
            tick()
            syncActivity()
        case .background:
            attempt { try keeper.tick() }
            if let end = session.timerEnd { notify(at: end, tag: tagName(session)) }
        default:
            break
        }
    }

    private func syncActivity() {
        guard let session = keeper.current else { return }
        Activities.show(session, tag: tagName(session))
    }

    private func notify(at end: Date, tag: String?) {
        let content = UNMutableNotificationContent()
        content.title = "done"
        if let tag { content.body = tag }
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, end.timeIntervalSinceNow), repeats: false)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "end", content: content, trigger: trigger))
    }

    private func cancelNotification() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: ["end"])
        center.removeDeliveredNotifications(withIdentifiers: ["end"])
    }

    // MARK: history

    func retag(_ session: Session, to tagID: String?) {
        var changed = session
        changed.tagID = tagID
        attempt { try store.save(changed, now: .now) }
        reload()
    }

    func delete(_ session: Session) {
        attempt { try store.deleteSession(session.id, now: .now) }
        files.delete(session.id)
        reload()
    }

    /// Frames per session are known from the video itself, since the frames are gone.
    func videoSeconds(_ id: String) -> Double {
        AVURLAsset(url: files.video(id)).duration.seconds
    }

    /// The session whose card is being shared.
    var sharing: Session?
    func share(_ session: Session) { sharing = session }

    #if DEBUG
    func show(_ stage: Stage, face: Face = Face()) {
        self.stage = stage
        self.face = face
    }
    #endif
}
