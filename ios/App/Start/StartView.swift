import ProveitCore
import SwiftUI

struct StartView: View {
    @Environment(AppModel.self) private var model
    @State private var starting = false

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            // Up to the top of `remind` and `look`, which are 44 high at every text size.
            let bottom = 226 * u + 44
            ZStack(alignment: .topLeading) {
                Palette.paper

                // Scrolls only if it does not fit, with very many tags or very
                // large text.
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        TagPicker(unit: u).padding(.trailing, 20 * u)
                        ModePicker(unit: u).padding(.top, 44 * u)
                    }
                    .padding(.leading, 28 * u)
                    .padding(.top, 98 * u)
                    .padding(.bottom, max(0, 278 * u - bottom))
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollIndicators(.hidden)
                .scrollDismissesKeyboard(.interactively)
                .padding(.top, f.top)
                .padding(.bottom, bottom)

                HStack {
                    Wordmark(drawing: .full, height: 58 * u)
                    Spacer()
                    LinkWord("history", size: 20) { model.path.append(.history) }
                        .overlay(alignment: .topTrailing) {
                            // Below `history`, however tall that is.
                            VStack(alignment: .trailing, spacing: -4 * u) {
                                LinkWord("history", size: 20) {}.hidden()
                                LinkWord("friends", size: 20) { model.path.append(.friends) }
                            }
                            .fixedSize()
                        }
                }
                .padding(.horizontal, 26 * u)
                .padding(.bottom, 8 * u)
                .background(Palette.paper)
                .padding(.top, f.top)

                StartCircle(unit: u) { start() }
                    .position(x: f.size.width / 2, y: f.size.height - 254 * u + 230 * u)

                LinkWord("remind", size: 20) { model.path.append(.remind) }
                    .dynamicTypeSize(...DynamicTypeSize.xxLarge) // longer, it would run into the circle
                    .padding(.leading, 26 * u)
                    .frame(width: f.size.width, height: f.size.height - 226 * u, alignment: .bottomLeading)

                LinkWord("look", size: 20) { model.path.append(.look) }
                    .padding(.trailing, 26 * u)
                    .frame(width: f.size.width, height: f.size.height - 226 * u, alignment: .bottomTrailing)
            }
            .foregroundStyle(Palette.ink)
            .ignoresSafeArea()
        }
        .ignoresSafeArea(.keyboard)
        .background(Palette.paper)
    }

    private func start() {
        guard !starting else { return }
        starting = true
        // Task starts something asynchronous, a bit like the go keyword.
        Task {
            await model.start()
            starting = false
        }
    }
}

/// The top of a big red circle, rising from the bottom of the screen.
struct StartCircle: View {
    let unit: CGFloat
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Circle()
                .fill(Palette.red)
                .overlay(alignment: .top) {
                    Text("start")
                        .font(.big(112 * unit))
                        .tracking(-0.01 * 112 * unit)
                        .foregroundStyle(.white)
                        .frame(height: 210 * unit)
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .frame(width: 460 * unit, height: 460 * unit)
    }
}

/// Tags, and `new`. Holding a tag offers rename and delete in the usual iOS menu.
private struct TagPicker: View {
    let unit: CGFloat
    @Environment(AppModel.self) private var model

    private enum Editing: Equatable { case new, tag(String) }
    @State private var editing: Editing?
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        Flow(across: 30 * unit, down: 8 * unit) {
            ForEach(Array(model.tags.enumerated()), id: \.element.id) { i, tag in
                if editing == .tag(tag.id) {
                    field
                } else {
                    let picked = model.choice.tagID == tag.id
                    Button { model.choose { $0.tagID = picked ? nil : tag.id } } label: {
                        word(tag.name).background { PenCircle(size: .small, shape: i, shown: picked, scale: unit) }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(picked ? .isSelected : [])
                    .contextMenu {
                        Button("rename") { edit(.tag(tag.id), tag.name) }
                        Button("delete", role: .destructive) { model.deleteTag(tag.id) }
                    }
                }
            }
            if editing == .new {
                field
            } else {
                Button { edit(.new, "") } label: { word("new").underlined(offset: -3 * unit) }.buttonStyle(.plain)
            }
        }
    }

    private func word(_ text: String) -> some View {
        Text(text).font(.words(28 * unit)).lineLimit(1).frame(minHeight: 44 * unit).contentShape(Rectangle())
    }

    private var field: some View {
        TextField("", text: $text)
            .font(.words(28 * unit))
            .tint(Palette.ink)
            .focused($focused)
            .submitLabel(.done)
            .textInputAutocapitalization(.never)
            .frame(minWidth: 90 * unit, minHeight: 44 * unit)
            .fixedSize()
            .underlined(offset: -3 * unit)
            .onSubmit(save)
            .onChange(of: focused) { _, now in if !now { save() } }
            .accessibilityLabel("tag name")
    }

    private func edit(_ what: Editing, _ name: String) {
        text = name
        editing = what
        // The field appears first, then it can take the keyboard.
        Task { focused = true }
    }

    private func save() {
        switch editing {
        case .new: model.addTag(text)
        case .tag(let id): model.renameTag(id, to: text)
        case nil: return
        }
        editing = nil
    }
}

struct ModePicker: View {
    let unit: CGFloat
    @Environment(AppModel.self) private var model

    private enum Number { case timer, work, rest }
    @FocusState private var editing: Number?
    @State private var text = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 16 * unit) {
            row(.stopwatch, 0) { EmptyView() }
            row(.timer, 1) {
                number(.timer, model.choice.timer)
                Text(model.choice.timer == 1 ? "minute" : "minutes").onTapGesture { edit(.timer) }
            }
            row(.pomodoro, 2) {
                number(.work, model.choice.work)
                Text("/").accessibilityHidden(true)
                number(.rest, model.choice.rest)
            }
        }
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                if editing != nil {
                    Spacer()
                    Button("done") { editing = nil }
                }
            }
        }
        .onChange(of: editing) { old, _ in save(old) }
    }

    private func row(_ mode: Plan.Mode, _ shape: Int, @ViewBuilder numbers: () -> some View) -> some View {
        let picked = model.choice.mode == mode
        return HStack(alignment: .firstTextBaseline, spacing: 12 * unit) {
            Button { model.choose { $0.mode = mode } } label: {
                Text(mode.rawValue).font(.big(80 * unit)).tracking(-0.8 * unit).fixedSize().contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(picked ? .isSelected : [])
            HStack(spacing: 6 * unit, content: numbers).font(.words(24 * unit)).lineLimit(1).fixedSize()
        }
        .frame(height: 80 * unit)
        .background { PenCircle(size: .large, shape: shape, shown: picked, scale: unit) }
    }

    /// Reads as text until it is tapped, then takes a number in the same place.
    @ViewBuilder
    private func number(_ which: Number, _ value: Int) -> some View {
        let label = switch which {
        case .timer: "timer minutes"
        case .work: "work minutes"
        case .rest: "break minutes"
        }
        if editing == which {
            TextField("", text: $text)
                .keyboardType(.numberPad)
                .focused($editing, equals: which)
                .tint(Palette.ink)
                .fixedSize()
                .frame(minWidth: 16 * unit)
                .underlined(offset: 3)
                .onChange(of: text) { _, new in text = String(new.filter(\.isNumber).prefix(3)) }
                .accessibilityLabel(label)
        } else {
            Text("\(value)")
                // Zero-size, and there so that the keyboard has somewhere to go.
                .background { TextField("", text: $text).keyboardType(.numberPad).focused($editing, equals: which).opacity(0).frame(width: 1, height: 1).accessibilityHidden(true) }
                .padding(.vertical, 10).contentShape(Rectangle())
                .onTapGesture { edit(which) }
                .accessibilityLabel(label)
                .accessibilityValue("\(value)")
                .accessibilityAddTraits(.isButton)
        }
    }

    private func edit(_ which: Number) {
        text = ""
        model.choose { $0.mode = which == .timer ? .timer : .pomodoro }
        editing = which
    }

    private func save(_ which: Number?) {
        guard let which, let value = Int(text), value > 0 else { return }
        model.choose {
            switch which {
            case .timer: $0.timer = value
            case .work: $0.work = value
            case .rest: $0.rest = value
            }
        }
        text = ""
    }
}
