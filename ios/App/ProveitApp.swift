import SwiftUI

// @main marks the program's entry point, like func main() in Go. The App
// protocol supplies the real main; we only describe what the window contains.
@main
struct ProveitApp: App {
    @State private var model = AppModel.launch()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model) // every view below can ask for it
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
        .fullScreenCover(item: $model.sharing) { ShareView(session: $0) }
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
    case look, history
    case day(String)
}

struct PageView: View {
    let page: Page
    var body: some View {
        switch page {
        case .look: LookView()
        case .history: HistoryView(period: Demo.period)
        case .day(let day): DayView(day: day)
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
