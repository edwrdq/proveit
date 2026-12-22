import ProveitCore
import SwiftUI

// Small parts of the pages about people, the same in both apps.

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
                .frame(minHeight: Platform.line(unit)).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// One line to type in, underlined, with the word that sends it.
struct Entry: View {
    let hint: String // what to type
    let send: String
    let unit: CGFloat
    var keys = Keys.any
    var start = ""
    let action: (String) async throws -> Void

    /// What is typed, so that a phone can show the right keyboard.
    enum Keys { case any, digits, email, address }
    @State private var text = ""
    @State private var problem: String?
    @State private var working = false
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 14 * unit) {
            Text(hint).font(.words(22 * unit)).padding(.bottom, -14 * unit).accessibilityHidden(true)
            TextField("", text: $text)
                .font(.words(28 * unit)).tint(Palette.ink).textFieldStyle(.plain).modifier(Keyboard(keys: keys))
                .autocorrectionDisabled().submitLabel(.go).focused($focused)
                .onSubmit(go).frame(minHeight: Platform.line(unit)).underlined(offset: 4).accessibilityLabel(hint)
            HStack {
                Button(action: go) {
                    Text(working ? "wait" : send).solidButton(unit)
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

/// The keyboard on the screen, where there is one.
private struct Keyboard: ViewModifier {
    let keys: Entry.Keys

    func body(content: Content) -> some View {
        #if os(iOS)
        let type: UIKeyboardType = switch keys { case .any: .default; case .digits: .numberPad; case .email: .emailAddress; case .address: .URL }
        // Lets iOS offer the address, and the code from the mail.
        let kind: UITextContentType? = switch keys { case .digits: .oneTimeCode; case .email: .emailAddress; default: nil }
        content.keyboardType(type).textContentType(kind).textInputAutocapitalization(.never)
        #else
        content
        #endif
    }
}

/// The ink button of these pages. What went wrong stands next to it.
struct SolidWord: View {
    let word: String
    let unit: CGFloat
    let action: () async throws -> Void
    @State private var working = false
    @State private var problem: String?

    init(_ word: String, _ unit: CGFloat, action: @escaping () async throws -> Void) {
        self.word = word
        self.unit = unit
        self.action = action
    }

    var body: some View {
        HStack {
            Button {
                guard !working else { return }
                working = true
                Task {
                    do { try await action(); problem = nil } catch { problem = (error as? ServerError)?.message ?? "did not work" }
                    working = false
                }
            } label: { Text(working ? "wait" : word).solidButton(unit) }
            .buttonStyle(.plain)
            if let problem { Text(problem).font(.words(20 * unit)).padding(.leading, 14 * unit) }
        }
    }
}

struct RemoteStill: View {
    let share: String
    /// Shown until the still is there.
    var empty = Palette.ink
    @Environment(AppModel.self) private var model
    @State private var image: Picture?

    var body: some View {
        empty
            .overlay { if let image { Image(picture: image).resizable().scaledToFill() } }
            .accessibilityHidden(true)
            .task(id: share) { image = await model.account.still(share) }
    }
}
