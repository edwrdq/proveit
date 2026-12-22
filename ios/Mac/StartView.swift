import ProveitCore
import SwiftUI

/// Reference: design/screens/desktop-start-mac.png.
struct StartView: View {
    @Environment(AppModel.self) private var model
    @State private var starting = false

    var body: some View {
        Sheet { u, size in
            // A click next to everything ends typing.
            Palette.paper.onTapGesture { NSApp.keyWindow?.makeFirstResponder(nil) }
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .top, spacing: 0) {
                    Wordmark(drawing: .full, height: 74 * u).offset(x: -2 * u)
                    HStack(spacing: 28 * u) {
                        Button { model.path = [.friends] } label: { Word("friends", 22, underline: true) }
                        Button { model.path = [.history] } label: { Word("history", 22, underline: true) }
                    }
                    .padding(.top, 16 * u)
                    .frame(width: 294 * u, alignment: .trailing)
                }
                .padding(.top, 66 * u).padding(.leading, 58 * u)

                // Scrolls when there are more tags than fit. The edges of the pen
                // circles hang out to the left, so the padding is inside.
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        TagPicker().padding(.top, 46 * u).frame(width: 560 * u, alignment: .leading)
                        ModePicker().padding(.top, 38 * u).padding(.bottom, 11 * u)
                    }
                    .padding(.leading, 58 * u)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .scrollIndicators(.never)
                .scrollBounceBehavior(.basedOnSize)

                HStack(spacing: 36 * u) {
                    Word("film", 28)
                    Pick("my desk", on: film == .desk, shape: 1) { model.choose { $0.film = .desk } }
                    Pick("my screen", on: film == .screen, shape: 2) { pickScreen() }
                }
                .padding(.leading, 58 * u).padding(.top, 8 * u).padding(.bottom, 48 * u)
            }
            .frame(width: 660 * u, height: size.height, alignment: .topLeading)

            // The picture gets whatever width the words leave.
            Seen().padding(.leading, 660 * u).padding(.top, 40 * u)

            StartCircle { start() }
                .frame(width: size.width, height: size.height, alignment: .bottomTrailing)
        }
    }

    private var film: AppModel.Source { model.choice.film ?? .desk }

    /// Also when it is picked already: that is how to take another window.
    private func pickScreen() {
        model.choose { $0.film = .screen }
        Task { if await !model.camera.pick(), model.camera.isAsking { model.choose { $0.film = .desk } } }
    }

    private func start() {
        guard !starting else { return }
        starting = true
        Task {
            await model.start()
            starting = false
        }
    }
}

/// What would be filmed now. `look` where macOS has not been asked yet.
private struct Seen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        let camera = model.camera
        Palette.night
            .overlay {
                if let picture = camera.picture {
                    Image(decorative: picture, scale: 1).resizable().scaledToFill()
                }
            }
            .clipped()
            .overlay(alignment: .topLeading) {
                Group {
                    if camera.source == .desk, camera.isRefused {
                        Button { Platform.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Camera")!) } label: { Big("allow the camera", 64, 64) }
                    } else if camera.isAsking {
                        Button { Task { await camera.ready() } } label: { Big("look", 64, 64) }
                    }
                }
                .foregroundStyle(Palette.chalk)
                .padding(.leading, 40 * u).padding(.top, 32 * u)
            }
    }
}

/// The part of a big red circle that fits into the corner. The frame is the window's.
struct StartCircle: View {
    let action: () -> Void
    @Environment(\.unit) private var u

    var body: some View {
        Button(action: action) {
            Circle().fill(Palette.red)
                .overlay(alignment: .top) { Big("start", 132, 240).offset(x: -24 * u).foregroundStyle(.white) }
                .contentShape(Circle())
        }
        .frame(width: 440 * u, height: 440 * u)
        .offset(x: 90 * u, y: 170 * u)
        .accessibilityLabel("start")
    }
}

/// A word that turned into a place to type. Enter or a click elsewhere saves, Escape does not.
private struct Field: View {
    let label: String
    var start = ""
    var digits = false
    let done: (String?) -> Void
    @State private var text = ""
    @State private var over = false // so that it is saved once
    @FocusState private var focused: Bool
    @Environment(\.unit) private var u

    var body: some View {
        TextField("", text: $text)
            .textFieldStyle(.plain).font(.words(28 * u)).tint(Palette.ink).autocorrectionDisabled()
            .focused($focused)
            .fixedSize()
            .frame(minWidth: (digits ? 20 : 90) * u, minHeight: 44 * u, alignment: .leading)
            .overlay(alignment: .bottom) { Rectangle().frame(height: 2 * u).offset(y: -5 * u) }
            .onSubmit { leave(text) }
            .onExitCommand { leave(nil) }
            .onChange(of: text) { _, new in if digits { text = String(new.filter(\.isNumber).prefix(3)) } }
            .onChange(of: focused) { _, now in if !now { leave(text) } }
            .onAppear {
                text = start
                Task { focused = true } // the field appears first, then it can take the keyboard
            }
            .accessibilityLabel(label)
    }

    private func leave(_ value: String?) {
        guard !over else { return }
        over = true
        done(value)
    }
}

/// Tags, and `new`. A right click on a tag offers rename and delete in the usual menu.
private struct TagPicker: View {
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u
    @State private var editing: String? // the tag whose name is typed. "" is a new one

    var body: some View {
        Flow(across: 34 * u, down: 8 * u) {
            ForEach(Array(model.tags.enumerated()), id: \.element.id) { i, tag in
                if editing == tag.id {
                    Field(label: "tag name", start: tag.name) { name in
                        editing = nil
                        if let name { model.renameTag(tag.id, to: name) }
                    }
                } else {
                    let picked = model.choice.tagID == tag.id
                    Pick(tag.name, on: picked, shape: i) { model.choose { $0.tagID = picked ? nil : tag.id } }
                        .contextMenu {
                            Button("rename") { editing = tag.id }
                            Button("delete", role: .destructive) { model.deleteTag(tag.id) }
                        }
                }
            }
            if editing == "" {
                Field(label: "tag name") { name in
                    editing = nil
                    if let name { model.addTag(name) }
                }
            } else {
                Button { editing = "" } label: { Word("new", 28, underline: true) }.accessibilityLabel("new tag")
            }
        }
    }
}

/// Stopwatch, timer and pomodoro with their numbers. Also for a room.
struct ModePicker: View {
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u
    private enum Number { case timer, work, rest }
    @State private var editing: Number?

    var body: some View {
        VStack(alignment: .leading, spacing: 18 * u) {
            row(.stopwatch, 0) { EmptyView() }
            row(.timer, 1) {
                number(.timer, "timer minutes", model.choice.timer, model.choice.timer == 1 ? " minute" : " minutes")
            }
            row(.pomodoro, 2) {
                number(.work, "work minutes", model.choice.work, " / ")
                number(.rest, "break minutes", model.choice.rest, "")
            }
        }
    }

    private func row(_ mode: Plan.Mode, _ shape: Int, @ViewBuilder numbers: () -> some View) -> some View {
        let picked = model.choice.mode == mode
        return HStack(spacing: 14 * u) {
            Button { model.choose { $0.mode = mode } } label: { Big(mode.rawValue, 108, 104).contentShape(Rectangle()) }
                .accessibilityAddTraits(picked ? .isSelected : [])
            HStack(spacing: 0, content: numbers).offset(y: 17 * u)
        }
        .background { PenCircle(size: .large, shape: shape, shown: picked, scale: u) } // around the numbers too
    }

    /// Reads as text until it is clicked, then takes a number in the same place.
    @ViewBuilder
    private func number(_ which: Number, _ label: String, _ value: Int, _ after: String) -> some View {
        if editing == which {
            Field(label: label, digits: true) { typed in
                editing = nil
                guard let new = typed.flatMap(Int.init), new > 0 else { return }
                model.choose {
                    switch which {
                    case .timer: $0.timer = new
                    case .work: $0.work = new
                    case .rest: $0.rest = new
                    }
                }
            }
            Word(after, 28)
        } else {
            Button {
                model.choose { $0.mode = which == .timer ? .timer : .pomodoro }
                editing = which
            } label: { Word("\(value)\(after)", 28) }
                .accessibilityLabel(label).accessibilityValue("\(value)")
        }
    }
}
