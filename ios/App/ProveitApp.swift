import SwiftUI

// @main marks the program's entry point, like func main() in Go. The App
// protocol supplies the real main; we only describe what the window contains.
@main
struct ProveitApp: App {
    var body: some Scene {
        WindowGroup {
            FirstPage()
        }
    }
}

/// Step 1 only: proves that our own app runs on the phone. The start screen
/// replaces it.
struct FirstPage: View {
    var body: some View {
        // A ZStack puts views on top of each other, first one at the back.
        ZStack(alignment: .topLeading) {
            Palette.paper.ignoresSafeArea()
            Wordmark(drawing: .full, height: 58)
                .padding(.leading, 26)
        }
    }
}
