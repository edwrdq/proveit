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

/// A word that does something: 24 points, 44 high. `asks` wants a second tap and
/// says so by changing the word, instead of opening a popup.
struct ActionWord: View {
    let word: String
    let unit: CGFloat
    var asks: String?
    let action: () async throws -> Void
    @State private var asking = false
    @State private var problem: String?
    @State private var working = false

    init(_ word: String, _ unit: CGFloat, asks: String? = nil, action: @escaping () async throws -> Void) {
        self.word = word
        self.unit = unit
        self.asks = asks
        self.action = action
    }

    var body: some View {
        Button {
            if asks != nil, !asking { asking = true; return }
            guard !working else { return }
            working = true
            Task {
                do { try await action(); problem = nil } catch { problem = (error as? ServerError)?.message ?? "did not work" }
                working = false
                asking = false
            }
        } label: {
            Text(problem ?? (asking ? asks ?? word : word))
                .font(.words(24 * unit)).multilineTextAlignment(.leading)
                .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// One line to type in, underlined, with the word that sends it.
struct Entry: View {
    let hint: String // for VoiceOver; the page's big word says it on screen
    let send: String
    let unit: CGFloat
    var keyboard = UIKeyboardType.default
    var content: UITextContentType?
    var start = ""
    let action: (String) async throws -> Void
    @State private var text = ""
    @State private var problem: String?
    @State private var working = false
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 14 * unit) {
            TextField("", text: $text)
                .font(.words(28 * unit)).tint(Palette.ink).keyboardType(keyboard).textContentType(content)
                .textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.go).focused($focused)
                .onSubmit(go).frame(minHeight: 44).underlined(offset: 4).accessibilityLabel(hint)
            HStack {
                Button(action: go) {
                    Text(working ? "wait" : send).font(.words(24 * unit)).foregroundStyle(Palette.paper)
                        .padding(.horizontal, 30 * unit).frame(minHeight: 56 * unit).background(Palette.ink)
                }
                .buttonStyle(.plain)
                if let problem { Text(problem).font(.words(20 * unit)).padding(.leading, 14 * unit) }
            }
        }
        .onAppear { text = start; focused = true }
    }

    private func go() {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, !working else { return }
        working = true
        Task {
            do { try await action(value); problem = nil } catch { problem = (error as? ServerError)?.message ?? "did not work" }
            working = false
        }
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

struct RemoteStill: View {
    let share: String
    @Environment(AppModel.self) private var model
    @State private var image: UIImage?

    var body: some View {
        Palette.ink
            .overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }
            .accessibilityHidden(true)
            .task(id: share) { image = await model.account.still(share) }
    }
}
