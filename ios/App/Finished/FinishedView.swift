import ProveitCore
import SwiftUI

struct FinishedView: View {
    let session: Session
    @Environment(AppModel.self) private var model

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            VStack(alignment: .leading, spacing: 0) {
                Footage(session: session, unit: u)
                    .frame(width: f.size.width, height: f.size.height - 324 * u)
                BigLines([Words.length(session.length)] + (model.tagName(session).map { ["of \($0)"] } ?? []),
                         size: 118, unit: u, width: f.size.width - 48 * u)
                    .padding(.leading, 24 * u)
                    .padding(.top, 24 * u)
                Spacer(minLength: 0)
                HStack {
                    Button { model.share(session) } label: {
                        Text("share").solidButton(u)
                    }
                    .buttonStyle(.plain)
                    Spacer()
                    SaveVideo(session: session, size: 22 * u)
                    Spacer()
                    Button { model.done() } label: {
                        Text("done").font(.words(22 * u)).frame(minHeight: 56 * u).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge) // three words have to fit
                .padding(.horizontal, 26 * u)
                .padding(.bottom, 32 * u)
            }
            .frame(width: f.size.width, height: f.size.height)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .statusBarHidden()
    }
}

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
