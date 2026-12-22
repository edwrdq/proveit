import SwiftUI

/// An underlined word that goes somewhere, like `history` and `back`.
struct LinkWord: View {
    let word: String
    var size: CGFloat = 22
    let action: () -> Void

    init(_ word: String, size: CGFloat = 22, action: @escaping () -> Void) {
        self.word = word
        self.size = size
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(word).font(.words(size)).underlined(offset: 4).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

extension View {
    /// The one solid button: paper on ink. The empty edge set matters: by default a
    /// background near the bottom of the phone runs on to the edge of the screen.
    func solidButton(_ unit: CGFloat) -> some View {
        font(.words(24 * unit)).foregroundStyle(Palette.paper)
            .padding(.horizontal, 30 * unit).frame(minHeight: 56 * unit)
            .background(Palette.ink, ignoresSafeAreaEdges: [])
    }

    /// The references put the line lower than SwiftUI's own underline does.
    func underlined(offset: CGFloat) -> some View {
        overlay(alignment: .bottom) { Rectangle().frame(height: 2).offset(y: offset - 4) }
    }
}

/// Words in a row at their full size, and one more at the right edge. With very
/// large text they do not fit, and go on to a second line instead of shrinking.
struct WordRow<Words: View, Last: View>: View {
    let spacing: CGFloat
    @ViewBuilder let words: Words
    @ViewBuilder let last: Last

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                HStack(spacing: spacing) { words }
                Spacer(minLength: 12)
                last
            }
            Flow(across: spacing, down: 6) {
                words
                last
            }
        }
    }
}

/// Puts views next to each other and starts a new row when one does not fit,
/// like words in a paragraph.
struct Flow: Layout {
    var across: CGFloat
    var down: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
        let rows = arrange(subviews, proposal.width ?? .infinity)
        return CGSize(width: proposal.width ?? rows.width, height: rows.height)
    }

    func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
        for (view, spot) in zip(subviews, arrange(subviews, bounds.width).spots) {
            view.place(at: CGPoint(x: bounds.minX + spot.minX, y: bounds.minY + spot.minY),
                       proposal: ProposedViewSize(spot.size))
        }
    }

    private func arrange(_ views: Subviews, _ width: CGFloat) -> (spots: [CGRect], width: CGFloat, height: CGFloat) {
        var spots: [CGRect] = [], x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0, widest: CGFloat = 0
        for view in views {
            var size = view.sizeThatFits(.unspecified)
            if size.width > width { size = view.sizeThatFits(ProposedViewSize(width: width, height: nil)) }
            if x > 0, x + size.width > width { x = 0; y += row + down; row = 0 }
            spots.append(CGRect(origin: CGPoint(x: x, y: y), size: size))
            x += size.width + across
            row = max(row, size.height)
            widest = max(widest, x - across)
        }
        return (spots, widest, y + row)
    }
}

/// The recording dot: on for the first 55% of every 1.6 seconds, then off.
struct RecordingDot: View {
    let blinks: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        if blinks, !reduceMotion {
            TimelineView(Blink()) { context in
                Circle().fill(Palette.red).opacity(Blink.isOn(context.date) ? 1 : 0)
            }
        } else {
            Circle().fill(Palette.red)
        }
    }

    /// Wakes only at the two moments per loop when something changes.
    private struct Blink: TimelineSchedule {
        static let loop = 1.6, on = 1.6 * 0.55

        static func isOn(_ date: Date) -> Bool {
            date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: loop) < on - 0.001
        }

        func entries(from start: Date, mode _: TimelineScheduleMode) -> AnyIterator<Date> {
            let first = (start.timeIntervalSinceReferenceDate / Blink.loop).rounded(.down) * Blink.loop
            var step = 0
            return AnyIterator {
                defer { step += 1 } // runs after the return value is worked out
                let t = first + Double(step / 2) * Blink.loop + (step % 2 == 0 ? 0.001 : Blink.on)
                return Date(timeIntervalSinceReferenceDate: t)
            }
        }
    }
}
