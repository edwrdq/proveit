import SwiftUI

// @main marks the program's entry point, like func main() in Go. The App
// protocol supplies the real main; we only describe what the window contains.
@main
struct ProveitApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var model = AppModel.launch()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model) // every view below can ask for it
                .onOpenURL { model.opened($0) }
                .onAppear { Demo.ready() }
                .task { await model.refreshPeople() }
                .onChange(of: phase) { _, new in model.phaseChanged(new) }
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        // Bindable gives $model.path, a two-way reference the stack can change
        // when somebody swipes back.
        @Bindable var model = model
        ZStack {
            screen($model.path)
        }
        // Text follows the size set in iOS up to 1.65 times, which makes the smallest
        // words here 33 points. Beyond that single words no longer fit the screen.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .fullScreenCover(item: $model.sharing) { ShareView(session: $0).dynamicTypeSize(...DynamicTypeSize.accessibility1) }
        .fullScreenCover(isPresented: $model.showsNews) {
            NewsView(nudges: model.news.nudges, kudos: model.news.kudos) { model.showsNews = false }
        }
    }

    @ViewBuilder // lets a function return different views from a switch
    private func screen(_ path: Binding<[Page]>) -> some View {
        switch model.stage {
        case .home:
            NavigationStack(path: path) {
                StartView()
                    .toolbar(.hidden, for: .navigationBar)
                    .navigationDestination(for: Page.self) { page in
                        PageView(page: page).toolbar(.hidden, for: .navigationBar)
                    }
            }
        case .countdown:
            CountdownView()
        case .recording:
            RecordingView(dimmed: Demo.dimmed)
        case .leftover(let session):
            LeftoverView(session: session)
        case .finished(let session):
            FinishedView(session: session)
        }
    }
}

/// Pages reached from the start screen, with the normal swipe to go back.
enum Page: Hashable {
    case look, remind, history, friends, addFriend, newGroup, settings
    case day(String), person(String), group(String), share(String)
    case together(String), room(String)
    case report(user: String?, share: String?)
}

struct PageView: View {
    let page: Page
    var body: some View {
        switch page {
        case .look: LookView()
        case .remind: RemindView()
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
        }
    }
}

// Hiding the navigation bar also turns off swiping back. This turns it on again.
extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
    override open func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }

    public func gestureRecognizerShouldBegin(_: UIGestureRecognizer) -> Bool { viewControllers.count > 1 }
}
