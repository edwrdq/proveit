import SwiftUI

/// The hand-drawn circles from design/pen-circles.json, in a 200 x 100 box.
struct PenCircles: Decodable {
    let small: [String]
    let large: [String]

    static let all: PenCircles = {
        guard let url = Bundle.main.url(forResource: "pen-circles", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let circles = try? JSONDecoder().decode(PenCircles.self, from: data)
        else { fatalError("bad pen-circles.json") }
        return circles
    }()
}

enum PenSize {
    case small, large
    var padding: CGSize { self == .small ? CGSize(width: 14, height: 2) : CGSize(width: 24, height: 11) }
    var seconds: Double { self == .small ? 0.4 : 0.55 }
    var shapes: [String] { self == .small ? PenCircles.all.small : PenCircles.all.large }
}

/// A circle that draws itself when `shown` turns true.
struct PenCircle: View {
    let size: PenSize
    /// Neighbours pass different numbers and so get different shapes.
    let shape: Int
    let shown: Bool
    var scale: CGFloat = 1
    var color = Palette.ink

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drawn = false

    var body: some View {
        Stretched(path: Path(svg: size.shapes[shape % size.shapes.count]) ?? Path())
            .trim(from: 0, to: drawn ? 1 : 0)
            .stroke(color, style: StrokeStyle(lineWidth: 3 * scale, lineCap: .round))
            .padding(.horizontal, -size.padding.width * scale)
            .padding(.vertical, -size.padding.height * scale)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .onAppear { draw(shown) }
            .onChange(of: shown) { _, now in draw(now) }
    }

    private func draw(_ on: Bool) {
        // Drawing takes a moment. Rubbing out does not.
        withAnimation(on && !reduceMotion ? .timingCurve(0.45, 0.1, 0.4, 1, duration: size.seconds) : nil) { drawn = on }
    }

    private struct Stretched: Shape {
        let path: Path
        func path(in rect: CGRect) -> Path {
            path.applying(CGAffineTransform(translationX: rect.minX, y: rect.minY)
                .scaledBy(x: rect.width / 200, y: rect.height / 100))
        }
    }
}
