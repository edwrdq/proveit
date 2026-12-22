import SwiftUI

/// Big words in tight lines. All lines shrink together until the longest fits,
/// and a line that would become too small ends in "…".
struct BigLines: View {
    let lines: [String]
    let size: CGFloat, unit: CGFloat, width: CGFloat

    init(_ lines: [String], size: CGFloat, unit: CGFloat, width: CGFloat) {
        self.lines = lines
        self.size = size
        self.unit = unit
        self.width = width
    }

    var body: some View {
        let natural = lines.map { Glyphs($0, size: size * unit, tracking: -0.015).width }.max() ?? 1
        let shrink = max(0.4, min(1, width / max(natural, 1)))
        let s = size * unit * shrink
        VStack(alignment: .leading, spacing: 0) {
            ForEach(lines, id: \.self) { line in
                // The measured width can be a hair too small: shrink that much more.
                Text(line).font(.big(s)).tracking(-0.015 * s).lineLimit(1).minimumScaleFactor(0.9)
                    .frame(height: s * 92 / 118)
            }
        }
        .frame(maxWidth: width, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}
