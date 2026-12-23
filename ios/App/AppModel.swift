import AVFoundation
#if os(iOS)
import Photos
#endif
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
        case home, countdown, recording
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
    let account: Account
    let uploader: Uploader
    let together: Together
    let voice: Voice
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

    init(files: Files, store: Store, demo: Bool = false) {
        self.files = files
        self.store = store
        keeper = Keeper(store: store)
        maker = Maker(files: files)
        account = Account(store: store, demo: demo)
        uploader = Uploader(account: account, files: files, store: store)
        together = Together(account: account)
        voice = Voice(account: account)
        if let saved = try? store.note("choice"), let choice = try? JSONDecoder().decode(Choice.self, from: Data(saved.utf8)) {
            self.choice = choice
        }
        if let saved = try? store.note("reminder"), let reminder = try? JSONDecoder().decode(Reminder.self, from: Data(saved.utf8)) {
            self.reminder = reminder
        }
        answeredWorking = (try? store.note("answeredWorking")) == "yes"
        account.signedOut = { [weak self] in self?.uploader.cancelAll() }
        maker.made = { [weak self] in self?.backUpSoon() }
        account.changed = { [weak self] in
            self?.dropDeleted()
            self?.reload()
        }
        together.model = self
        reload()
    }

    func reload() {
        tags = attempt { try store.tags() } ?? tags
        sessions = attempt { try store.sessions().filter { !$0.isRunning } } ?? sessions
        if !tags.contains(where: { $0.id == choice.tagID }) { choice.tagID = nil }
        scheduleReminders()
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

    enum Source: String, Codable { case desk, screen }

    struct Choice: Codable, Equatable {
        var mode = Plan.Mode.stopwatch
        var tagID: String?
        var timer = Defaults.timerMinutes
        var work = Defaults.pomodoroWorkMinutes
        var rest = Defaults.pomodoroBreakMinutes
        var film: Source? // only a computer has a choice. nil is the desk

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
        syncSoon()
    }

    func renameTag(_ id: String, to name: String) {
        attempt { try store.renameTag(id, to: name, now: .now) }
        reload()
        syncSoon()
    }

    func deleteTag(_ id: String) {
        attempt { try store.deleteTag(id, now: .now) }
        reload()
        syncSoon()
    }

    func tagName(_ session: Session) -> String? { attempt { try store.tagName(session.tagID) } ?? nil }

    // MARK: a session

    /// Without the camera a session still runs. It just has no video.
    func start() async {
        let ready = await camera.ready()
        #if os(macOS)
        // Closing macOS's picker of screens means not to start yet.
        if !ready, choice.film == .screen { return }
        #else
        _ = ready
        #endif
        if choice.mode == .timer {
            // Asked here, where the reason is obvious. Refusing is fine.
            _ = await allowNotifications()
        }
        begin(choice.plan)
    }

    /// Everything that may ask something has been asked by now, so a session with
    /// others starts at the right moment.
    func begin(_ plan: Plan) {
        guard let session = attempt({ try keeper.start(plan, tagID: choice.tagID) }) else { return }
        attempt { try files.prepare(session.id) }
        Diagnostics.note("start \(session.id) \(session.plan.mode)")
        lastSlot = -1
        scheduleReminders() // not today any more
        enterRecording()
    }

    private func enterRecording() {
        path = []
        camera.start()
        refresh()
        stage = .recording
        syncActivity()
        // With voice on, the others can start it while this phone is locked.
        if inBackground { notifyAtEnd() }
        ticker?.invalidate()
        let ticker = Timer(timeInterval: 0.5, repeats: true) { [weak self] _ in
            // Timers fire on the main thread; this tells the compiler so.
            MainActor.assumeIsolated { self?.tick() }
        }
        ticker.tolerance = 0.1 // lets the phone group wake-ups
        RunLoop.main.add(ticker, forMode: .common) // also while a menu is open or a window is dragged
        self.ticker = ticker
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

    private var inBackground: Bool { Platform.isAsleep }

    private func filmIfDue(_ session: Session, _ now: Date) {
        guard !inBackground,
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

    var currentTag: String? { keeper.current.flatMap(tagName) ?? pretendTag }
    private var pretendTag: String? // only for CI's pictures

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
        // During a voice chat the app runs in the background too. Then "done" must stay.
        if !inBackground { cancelNotification() }
        account.report(nil, tag: nil)
        together.leave()
        syncSoon()
        Diagnostics.note("""
            end \(session.id) counted \(Int(session.length))s \
            ran \(Int(session.running(at: session.endedAt!)))s frames \(files.frameList(session.id).count)
            """)
        reload()
        stage = .finished(session)
        #if os(macOS)
        small = false
        // It may be behind other windows.
        if session.plan.mode == .timer, !NSApp.isActive { notifyDone(tagName(session)) }
        #endif
        maker.make(session.id)
    }

    /// Black, with the seconds until everybody starts. And back, for who leaves.
    func countDown(_ on: Bool) { stage = on ? .countdown : .home }

    /// From the finished screen to history, as `done` does.
    func done() {
        path = [.history]
        stage = .home
    }

    // MARK: launching, leaving and returning

    private func recover() {
        dropDeleted()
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
        if phase == .active {
            scheduleReminders()
            cancelNotification()
            Task { await refreshPeople() }
        }
        guard stage == .recording, let session = keeper.current else { return }
        Diagnostics.note("app \(phase)")
        switch phase {
        case .active:
            tick()
            syncActivity()
        case .background:
            attempt { try keeper.tick() }
            notifyAtEnd()
        default:
            break
        }
    }

    private func syncActivity() {
        guard let session = keeper.current else { return }
        Activities.show(session, tag: tagName(session))
        account.report(session, tag: tagName(session))
    }

    private func notifyAtEnd() {
        guard let session = keeper.current, let end = session.timerEnd else { return }
        notifyDone(tagName(session), in: end.timeIntervalSinceNow)
    }

    private func notifyDone(_ tag: String?, in seconds: TimeInterval = 0) {
        let content = UNMutableNotificationContent()
        content.title = "done"
        if let tag { content.body = tag }
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, seconds), repeats: false)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "end", content: content, trigger: trigger))
    }

    private func cancelNotification() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: ["end"])
        center.removeDeliveredNotifications(withIdentifiers: ["end"])
    }

    // MARK: reminders

    private(set) var reminder = Reminder()

    func remind(_ change: (inout Reminder) -> Void) {
        change(&reminder)
        if let data = try? JSONEncoder().encode(reminder) {
            attempt { try store.setNote("reminder", String(decoding: data, as: UTF8.self)) }
        }
        scheduleReminders()
    }

    /// Asks the first time only. false if refused.
    func allowNotifications() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    /// Hands iOS the next 30 reminders, which it shows without the app. They are
    /// single ones and not a weekly repeat, so that today's can be left out after
    /// some work. iOS keeps 64 at most. Done again whenever the app is opened.
    private func scheduleReminders() {
        guard !Demo.running else { return }
        let center = UNUserNotificationCenter.current(), most = 30
        let worked = Set(sessions.map(\.day) + [keeper.current?.day].compactMap { $0 })
        let times = reminder.next(most, after: .now, worked: worked, calendar: .current)
        // Adding one with a known name replaces the old one.
        for (i, time) in times.enumerated() {
            let content = UNMutableNotificationContent()
            content.title = "proveit???"
            content.sound = .default
            center.add(UNNotificationRequest(identifier: "remind-\(i)", content: content,
                                             trigger: UNCalendarNotificationTrigger(dateMatching: time, repeats: false)))
        }
        center.removePendingNotificationRequests(withIdentifiers: (times.count..<most).map { "remind-\($0)" })
        center.removeDeliveredNotifications(withIdentifiers: (0..<most).map { "remind-\($0)" })
    }

    // MARK: history

    func retag(_ session: Session, to tagID: String?) {
        var changed = session
        changed.tagID = tagID
        attempt { try store.save(changed, now: .now) }
        reload()
        syncSoon()
    }

    func delete(_ session: Session) {
        attempt { try store.deleteSession(session.id, now: .now) }
        files.delete(session.id)
        uploader.cancel(session.id)
        reload()
        syncSoon()
    }

    /// A session deleted on another device: its pictures and video go here too.
    /// Goes by the folders that are there, never by a name the server made up.
    private func dropDeleted() {
        guard let deleted = attempt({ try store.deletedSessions() }), !deleted.isEmpty else { return }
        for id in files.sessions() where deleted.contains(id) { files.delete(id) }
        for job in uploader.jobs where deleted.contains(job.session) { uploader.cancel(job.session) }
    }

    // MARK: people

    /// Changes go to the server a moment later, when there is one.
    private func syncSoon() { Task { await account.sync() } }

    func refreshPeople() async {
        guard account.isSignedIn else { return }
        await account.sync()
        try? await account.loadFeed()
        await uploader.resume()
        backUpSoon()
        // Not over a running session: that is what the nudge was about.
        guard stage == .home, !showsNews else { return }
        let feed = account.feed
        guard !feed.nudges.isEmpty || !feed.kudos.isEmpty else { return }
        func names(_ people: [Person]) -> [String] { NSOrderedSet(array: people.map(\.username)).array as! [String] }
        news = (names(feed.nudges.map(\.from)), names(feed.kudos.map(\.from)))
        showsNews = true
        let ids = feed.nudges.map(\.id) + feed.kudos.map(\.id)
        try? await account.act("POST", "/seen", ["ids": .strings(ids)])
    }

    /// Does nothing unless backup is on.
    func backUpSoon() { Task { await uploader.backUp { self.sessions } } }

    private(set) var news: (nudges: [String], kudos: [String]) = ([], [])
    var showsNews = false

    func signedIn() { Task { await refreshPeople() } }

    /// Asked when the first friend is there, and never again after an answer.
    var askAboutWorking: Bool { !answeredWorking && account.me?.showsWorking == false }
    private var answeredWorking = false

    func showWorking(_ on: Bool) async throws {
        try await account.change(["showsWorking": .bool(on)])
        answeredWorking = true
        attempt { try store.setNote("answeredWorking", "yes") }
        if on, let session = keeper.current { account.report(session, tag: tagName(session)) }
    }

    /// proveit://add/CODE and proveit://join/CODE, from the page behind a link.
    func opened(_ url: URL) {
        guard url.scheme == "proveit", let kind = url.host(), stage == .home else { return }
        code = url.lastPathComponent
        guard account.isSignedIn else { path = [.friends]; return }
        path = [.friends, kind == "join" ? .newGroup : .addFriend]
    }

    @ObservationIgnored private var code = ""
    var hasCode: Bool { !code.isEmpty }
    /// The code from a link, once.
    func takeCode() -> String {
        defer { Task { code = "" } }
        return code
    }

    func link(_ path: String) -> URL? { account.address?.appending(path: path) }
    func open(_ page: String) { if let url = link(page) { Platform.open(url) } }

    #if os(iOS)
    /// Saves somebody's video, because they asked for it. Says how it went.
    func saveToPhotos(_ remote: URL) async throws -> String {
        guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized else { return "allow photos in settings" }
        let (loaded, _) = try await URLSession.shared.download(from: remote)
        let file = URL.temporaryDirectory.appending(path: "\(newID()).mp4")
        try FileManager.default.moveItem(at: loaded, to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        try await PHPhotoLibrary.shared().performChanges { _ = PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: file) }
        return "saved"
    }
    #endif

    /// Frames per session are known from the video itself, since the frames are gone.
    func videoSeconds(_ id: String) -> Double {
        AVURLAsset(url: files.video(id)).duration.seconds
    }

    #if os(macOS)
    /// The corner timer instead of the window.
    var small = false
    #endif

    /// The session whose card is being shared.
    var sharing: Session?
    func share(_ session: Session) { sharing = session }

    #if DEBUG
    func pretendNews() { news = (["ann"], ["ben", "cat"]); showsNews = true }
    func show(_ stage: Stage, face: Face = Face()) {
        self.stage = stage
        self.face = face
        pretendTag = "chem"
    }
    #endif
}
