import SwiftUI

/// Ending takes a hold of about a second. A pen circle draws itself around the
/// word meanwhile, and the session ends when it closes. A quick tap only shows
/// `hold`.
struct EndWord: View {
    let unit: CGFloat
    let action: () -> Void
    private let seconds = 0.9

    @State private var drawn: CGFloat = 0
    @State private var hint = false

    var body: some View {
        Text(hint ? "hold" : "end")
            .background {
                Outline().trim(from: 0, to: drawn)
                    .stroke(Palette.chalk, style: StrokeStyle(lineWidth: 3 * unit, lineCap: .round))
                    .padding(.horizontal, -14 * unit).padding(.vertical, -2 * unit)
            }
            .contentShape(Rectangle().inset(by: -12))
            .onLongPressGesture(minimumDuration: seconds, maximumDistance: 60) {
                Platform.tap()
                action()
            } onPressingChanged: { pressing in
                if pressing {
                    withAnimation(.linear(duration: seconds)) { drawn = 1 }
                } else {
                    withAnimation(nil) { drawn = 0 }
                    showHint()
                }
            }
            .accessibilityElement()
            .accessibilityLabel("end")
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { action() } // a double tap is deliberate enough
    }

    private func showHint() {
        hint = true
        Task {
            try? await Task.sleep(for: .seconds(1.2))
            hint = false
        }
    }

    private struct Outline: Shape {
        func path(in rect: CGRect) -> Path {
            (Path(svg: PenCircles.all.small[1]) ?? Path()).applying(
                CGAffineTransform(translationX: rect.minX, y: rect.minY).scaledBy(x: rect.width / 200, y: rect.height / 100))
        }
    }
}
