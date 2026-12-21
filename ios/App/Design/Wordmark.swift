import SwiftUI

/// The handwritten name. It writes itself in once per launch, stroke by stroke,
/// and the red dot lands last.
struct Wordmark: View {
    let drawing: Drawing
    let height: CGFloat
    var color = Palette.ink
    var writes = Writes.oncePerLaunch
    var label = "proveit"

    enum Writes { case oncePerLaunch, always }

    // @Environment reads a value the system provides, here the user's setting.
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    // SwiftUI views are values that get rebuilt all the time. @State is storage
    // that outlives the rebuilds; changing it redraws the view.
    @State private var written = false

    /// Just there, with no writing.
    @State private var still = false

    @MainActor private static var hasPlayed = false

    var body: some View {
        let scale = height / drawing.viewBox.height
        let pen = PenTiming(drawing)

        ZStack(alignment: .topLeading) {
            ForEach(drawing.strokes.indices, id: \.self) { i in
                Fitted(path: drawing.strokes[i], viewBox: drawing.viewBox)
                    // trim keeps only the first part of the line, so growing it
                    // from 0 to 1 looks like writing.
                    .trim(from: 0, to: written ? 1 : 0)
                    .stroke(color, style: StrokeStyle(
                        lineWidth: drawing.strokeWidth * scale, lineCap: .round, lineJoin: .round))
                    .animation(
                        still ? nil : .timingCurve(0.45, 0.1, 0.4, 1, duration: pen.strokes[i].duration)
                            .delay(pen.strokes[i].start),
                        value: written)
            }
            if let dot = drawing.dot {
                Fitted(path: Path(ellipseIn: dot), viewBox: drawing.viewBox)
                    .fill(Palette.red)
                    .opacity(written ? 1 : 0)
                    .animation(still ? nil : .linear(duration: 0.01).delay(pen.dot), value: written)
            }
        }
        .frame(width: drawing.viewBox.width * scale, height: height)
        .onAppear {
            // Only the one on the start screen counts as the launch.
            still = reduceMotion || (writes == .oncePerLaunch && Wordmark.hasPlayed)
            written = true
            if writes == .oncePerLaunch { Wordmark.hasPlayed = true }
        }
        // VoiceOver reads one word instead of twenty shapes.
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isImage)
    }
}

/// When each stroke starts and how long it takes, in seconds.
///
/// Worked out from the length of the strokes, so a redrawn wordmark gets sensible
/// timing. For the current one it lands close to the times in phone-start.html.
struct PenTiming {
    var strokes: [(start: Double, duration: Double)] = []
    var dot: Double

    init(_ drawing: Drawing) {
        let unitsPerSecond = 2900.0, shortest = 0.05, lift = 0.035
        var now = 0.25
        for stroke in drawing.strokes {
            let duration = max(shortest, stroke.length / unitsPerSecond)
            strokes.append((now, duration))
            now += duration + lift
        }
        dot = now
    }
}

/// A path drawn in viewBox units, scaled to whatever frame it is given.
private struct Fitted: Shape {
    let path: Path
    let viewBox: CGRect

    func path(in rect: CGRect) -> Path {
        let scale = rect.height / viewBox.height
        return path.applying(
            CGAffineTransform(scaleX: scale, y: scale)
                .translatedBy(x: -viewBox.minX, y: -viewBox.minY))
    }
}
