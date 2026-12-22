import ProveitCore
import SwiftUI

// @main marks the program's entry point, like func main() in Go.
//
// The windows are made by hand in the Delegate below, because closing the big one
// while recording only makes it small. SwiftUI's own windows cannot do that. It
// still gives us the menus, which is why there is a Settings scene with nothing in it.
@main
struct ProveitApp: App {
    @NSApplicationDelegateAdaptor(Delegate.self) private var delegate

    var body: some Scene {
        Settings { EmptyView() }
            .commands {
                CommandGroup(replacing: .appSettings) {}
                CommandGroup(replacing: .help) {}
            }
    }
}

@MainActor
final class Delegate: NSObject, NSApplicationDelegate, NSWindowDelegate {
    private let model = AppModel.launch()
    private var window: NSWindow!
    private var corner: NSPanel?
    private var isSeen = true { didSet { if isSeen != oldValue { arrange() } } }

    func applicationDidFinishLaunching(_: Notification) {
        window = NSWindow(contentRect: CGRect(x: 0, y: 0, width: 1200, height: 760),
                          styleMask: [.titled, .closable, .miniaturizable, .resizable, .fullSizeContentView], backing: .buffered, defer: false)
        window.title = "proveit"
        window.titleVisibility = .hidden
        window.titlebarAppearsTransparent = true
        window.titlebarSeparatorStyle = .none
        // An empty toolbar makes the top about 40 points high, as in the design.
        window.toolbar = NSToolbar()
        window.toolbarStyle = .unifiedCompact
        window.backgroundColor = NSColor(Palette.paper)
        window.isReleasedWhenClosed = false
        window.contentMinSize = CGSize(width: 800, height: 507)
        let content = NSHostingView(rootView: RootView().environment(model))
        content.sizingOptions = [] // the window decides how big it is, not what is in it
        window.contentView = content
        window.setContentSize(CGSize(width: 1200, height: 760))
        window.center()
        if !Demo.running { window.setFrameAutosaveName("main") }
        window.delegate = self
        window.makeKeyAndOrderFront(nil)
        NSApp.activate()

        model.camera.stopped = { [model] in
            // During a session only the filming stops.
            if model.stage == .home { model.choose { $0.film = .desk } }
        }
        watch()
        Task { await model.refreshPeople() }
        #if DEBUG
        // A moment later, when the corner timer has its window too.
        if Demo.running { Task { try? await Task.sleep(for: .seconds(1)); Demo.ready((corner ?? window).windowNumber) } }
        #endif
    }

    /// Runs `arrange` now and again after every change of what it reads.
    private func watch() {
        withObservationTracking { arrange() } onChange: { [weak self] in
            // Called just before the change, so look at it a moment later.
            Task { @MainActor in self?.watch() }
        }
    }

    /// Makes the windows and the camera fit what the app is doing.
    private func arrange() {
        let recording = model.stage == .recording, paused = model.face.paused, film = model.choice.film ?? .desk
        let start = model.stage == .home && model.path.isEmpty && !model.showsNews
        // The webcam is off in a pause. The screen stays open: opening it again could ask again.
        let previews = start && isSeen, films = recording && (!paused || film == .screen)
        let waiting = model.stage == .countdown || (model.together.room != nil)
        show(corner: model.small && recording)
        Task {
            model.camera.look(at: film, preview: previews, films: films)
            Platform.keepAwake((recording && !paused) || waiting)
        }
    }

    // MARK: windows

    private func show(corner on: Bool) {
        if on, corner == nil {
            let size = CGSize(width: 372, height: 128)
            let room = (window.screen ?? NSScreen.main)?.visibleFrame ?? .zero // without menu bar and Dock
            let panel = NSPanel(contentRect: CGRect(origin: CGPoint(x: room.maxX - 34 - size.width, y: room.minY + 34), size: size),
                                styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
            panel.title = "proveit timer"
            panel.level = .floating
            panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary] // also over full screen apps
            panel.hidesOnDeactivate = false
            panel.isReleasedWhenClosed = false
            panel.backgroundColor = .black
            panel.contentView = FirstClickView(rootView: CornerTimer().environment(model))
            corner = panel
            panel.orderFrontRegardless()
            window.orderOut(nil)
        } else if !on, let old = corner {
            corner = nil
            window.makeKeyAndOrderFront(nil)
            old.orderOut(nil)
        }
    }

    /// Nobody should end a session by accident.
    func windowShouldClose(_: NSWindow) -> Bool {
        guard model.stage == .recording else { return true }
        model.small = true
        return false
    }

    func windowDidChangeOcclusionState(_: Notification) { isSeen = window.occlusionState.contains(.visible) }

    func window(_: NSWindow, willUseFullScreenPresentationOptions proposed: NSApplication.PresentationOptions) -> NSApplication.PresentationOptions {
        proposed.union(.autoHideToolbar)
    }

    func applicationShouldTerminateAfterLastWindowClosed(_: NSApplication) -> Bool { corner == nil }

    /// A click on the icon in the Dock.
    func applicationShouldHandleReopen(_: NSApplication, hasVisibleWindows _: Bool) -> Bool {
        if corner != nil { model.small = false } else { window.makeKeyAndOrderFront(nil) }
        return false
    }

    func applicationDidBecomeActive(_: Notification) {
        model.camera.checkPermission() // it may just have been changed in System Settings
        model.phaseChanged(.active)
    }

    /// proveit://add/CODE and proveit://join/CODE
    func application(_: NSApplication, open urls: [URL]) {
        urls.first.map(model.opened)
        window?.makeKeyAndOrderFront(nil)
    }
}

/// The corner timer lies over other apps. Without this, the first click would only bring proveit to the front.
private final class FirstClickView<Content: View>: NSHostingView<Content> {
    override func acceptsFirstMouse(for _: NSEvent?) -> Bool { true }
}

struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        screen.ignoresSafeArea().buttonStyle(.plain)
    }

    @ViewBuilder // lets a function return different views from a switch
    private var screen: some View {
        switch model.stage {
        case .home:
            if model.showsNews {
                NewsView(nudges: model.news.nudges, kudos: model.news.kudos) { model.showsNews = false }
            } else if let page = model.path.last {
                PageView(page: page).id(page) // a new page, not the old one with other content
            } else {
                StartView()
            }
        case .countdown: CountdownView()
        case .recording: RecordingView()
        case .leftover(let session): LeftoverView(session: session)
        case .finished(let session): FinishedView(session: session)
        }
    }
}

struct PageView: View {
    let page: Page
    @Environment(AppModel.self) private var model

    var body: some View {
        switch page {
        case .look, .remind: StartView() // only on a phone
        case .history: HistoryView(period: Demo.period, offset: Demo.offset)
        case .day(let day): DayView(day: day)
        case .friends: FriendsView()
        case .addFriend: AddFriendView()
        case .newGroup: NewGroupView()
        case .settings: SettingsView()
        case .person(let id): PersonView(id: id)
        case .group(let id): GroupView(id: id)
        case .share(let id): SharedView(id: id)
        case .together(let id): TogetherView(group: id)
        case .room(let id): RoomView(group: id)
        case .report(let user, let share): ReportView(user: user, share: share)
        case .audience(let id):
            if let session = model.sessions.first(where: { $0.id == id }) { AudienceView(session: session) { model.path.removeLast() } }
        }
    }
}
