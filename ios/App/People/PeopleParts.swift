import ProveitCore
import SwiftUI

/// The frame of every page about people: a big word, `back`, and content below.
struct BigPage<Content: View>: View {
    let title: String
    var back = "back"
    @ViewBuilder let content: (CGFloat, CGFloat) -> Content // unit, width
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(alignment: .firstTextBaseline) {
                        BigLines([title], size: 80, unit: u, width: 270 * u)
                        Spacer(minLength: 0)
                        LinkWord(back, size: 22 * u) { dismiss() }
                    }
                    .padding(.horizontal, 26 * u)
                    .padding(.bottom, 18 * u)
                    content(u, f.size.width)
                }
                .padding(.top, f.top)
                .padding(.bottom, 40 * u)
                .frame(minHeight: f.size.height, alignment: .top)
            }
            .scrollIndicators(.hidden)
            .scrollDismissesKeyboard(.interactively)
            .ignoresSafeArea(.container)
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .buttonStyle(.plain)
    }
}

/// Shared sessions, drawn like days in history: the longer, the wider.
struct ShareRows: View {
    let shares: [Feed.Share]
    let unit: CGFloat, width: CGFloat
    /// Whose it is, or on a person's own page, when it was.
    var byName = true
    @Environment(AppModel.self) private var model

    var body: some View {
        let longest = max(shares.map(\.length).max() ?? 1, 1)
        LazyVStack(alignment: .leading, spacing: 10 * unit) {
            ForEach(shares) { share in
                Button { model.path.append(.share(share.id)) } label: {
                    HStack(spacing: 14 * unit) {
                        RemoteStill(share: share.id)
                            .frame(width: max(24, 230 / 390 * width * share.length / longest), height: 70 * unit).clipped()
                        VStack(alignment: .leading, spacing: 0) {
                            Text(byName ? share.by.username : Self.day(share.day)).frame(height: 34 * unit)
                            Text(Words.length(share.length)).frame(height: 34 * unit)
                        }
                        .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .font(.big(38 * unit))
    }

    static func day(_ text: String) -> String {
        Day(text)?.noon(.current).formatted(.dateTime.day().month(.abbreviated)).lowercased() ?? ""
    }
}
