import ProveitCore
import SwiftUI

/// On a group's page: open a room, or join the one that is there.
struct TogetherLine: View {
    let group: Feed.Group
    let unit: CGFloat, width: CGFloat
    @Environment(AppModel.self) private var model

    var body: some View {
        Group {
            if let room = group.room, let first = room.people.first(where: { $0.id != model.account.me?.id }) ?? room.people.first {
                VStack(alignment: .leading, spacing: 0) {
                    let others = room.people.count - 1
                    let who = first.username + (others > 0 ? " + \(others)" : " is")
                    BigLines([who + (room.started ? " working" : " waiting")], size: 56, unit: unit, width: width - 52 * unit)
                    Text(room.words).font(.words(22 * unit)).padding(.top, 2 * unit)
                    SolidWord("join", unit) { try await model.together.join(group.id) }.padding(.top, 12 * unit)
                }
            } else {
                Button { model.path.append(.together(group.id)) } label: {
                    Text("study together").font(.big(56 * unit)).lineLimit(1).minimumScaleFactor(0.6).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        // Somebody may open a room while this page is on screen.
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(4))
                if !Task.isCancelled, !Demo.running { try? await model.account.loadFeed() }
            }
        }
    }
}

/// What it will be: the same choice as on the start screen. Also used to change it while waiting.
struct TogetherView: View {
    let group: String
    @Environment(AppModel.self) private var model

    var body: some View {
        let waiting = model.together.room != nil
        BigPage(title: "together") { u, _ in
            VStack(alignment: .leading, spacing: 34 * u) {
                ModePicker(unit: u)
                SolidWord(waiting ? "change" : "open", u) {
                    guard waiting else { return try await model.together.join(group) }
                    try await model.together.change()
                    model.path.removeLast()
                }
            }
            .padding(.leading, 28 * u)
            .padding(.trailing, 20 * u)
            .padding(.top, 20 * u)
        }
    }
}

/// Who is there, and the red circle. Anybody can start.
struct RoomView: View {
    let group: String
    @Environment(AppModel.self) private var model
    @State private var problem: String?

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit, room = model.together.room
            ZStack(alignment: .topLeading) {
                Palette.paper
                ScrollView {
                    VStack(alignment: .leading, spacing: 6 * u) {
                        ForEach(room?.people ?? []) { person in
                            let says = voice(of: person, room)
                            HStack(alignment: .firstTextBaseline, spacing: 12 * u) {
                                BigLines([person.username], size: 80, unit: u, width: f.size.width - (says == nil ? 52 : 140) * u).fixedSize()
                                if let says { Text(says).font(.words(22 * u)).dynamicTypeSize(...DynamicTypeSize.xxLarge).fixedSize() }
                            }
                            .accessibilityElement(children: .combine)
                        }
                        if let problem = problem ?? model.voice.problem { Text(problem).font(.words(22 * u)) }
                    }
                    .padding(.horizontal, 26 * u)
                    .padding(.top, 100 * u)
                    .padding(.bottom, 24 * u)
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollIndicators(.hidden)
                .padding(.top, f.top)
                .padding(.bottom, 320 * u)

                VoiceWords(group: group, unit: u)
                    .padding(.leading, 26 * u)
                    .frame(width: f.size.width, height: f.size.height - 278 * u, alignment: .bottomLeading)

                HStack(alignment: .firstTextBaseline) {
                    // Tapping it changes it, like the numbers on the start screen.
                    Button { model.path.append(.together(group)) } label: {
                        BigLines([room?.words ?? ""], size: 80, unit: u, width: 262 * u)
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("changes it")
                    Spacer(minLength: 0)
                    LinkWord("leave", size: 22 * u) { model.together.leave() }
                }
                .padding(.horizontal, 26 * u)
                .padding(.bottom, 8 * u)
                .background(Palette.paper)
                .padding(.top, f.top)

                StartCircle(unit: u) {
                    Task { do { try await model.together.start() } catch { problem = (error as? ServerError)?.message ?? "did not work" } }
                }
                .position(x: f.size.width / 2, y: f.size.height - 254 * u + 230 * u)
            }
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .modifier(StaysAwake())
    }

    /// My own is known right away, the others' from the server.
    private func voice(of person: Person, _ room: Room?) -> String? {
        let voice = model.voice
        if person.id == model.account.me?.id { return voice.isOn ? (voice.isMuted ? "muted" : "voice") : nil }
        return room?.voice?[person.id].map { $0 == "muted" ? "muted" : "voice" }
    }
}

/// The seconds until everybody starts. Minutes, for somebody waiting for the next
/// block of a pomodoro.
struct CountdownView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            ZStack(alignment: .topLeading) {
                Color.black
                TimelineView(.periodic(from: .now, by: 0.1)) { context in
                    let left = Demo.running ? 3 : max(1, Int((model.together.startsAt ?? .now).timeIntervalSince(context.date).rounded(.up)))
                    let text = left < 100 ? "\(left)" : "\((left + 59) / 60)m"
                    Text(text).font(.big((text.count > 1 ? 300 : 452) * u)).lineLimit(1).minimumScaleFactor(0.4)
                        .frame(width: f.size.width, height: f.size.height * 0.72)
                        .accessibilityLabel(left < 100 ? "starts in \(left) seconds" : "starts in \((left + 59) / 60) minutes")
                }
                HStack(alignment: .firstTextBaseline) {
                    Text((model.together.room?.people ?? []).map(\.username).joined(separator: "  "))
                        .font(.big(44 * u)).lineLimit(2).minimumScaleFactor(0.5)
                    Spacer(minLength: 16 * u)
                    Button("leave") { model.together.leave() }.buttonStyle(.plain).font(.big(44 * u)).fixedSize()
                }
                .padding(.horizontal, 26 * u)
                .frame(width: f.size.width, height: f.size.height - 40 * u, alignment: .bottom)
            }
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.chalk)
        .background(.black)
        .statusBarHidden()
        .modifier(StaysAwake())
    }
}

/// A phone that locks itself would miss the start.
private struct StaysAwake: ViewModifier {
    func body(content: Content) -> some View {
        // Not switched off on disappearing: the next screen may appear before this one
        // goes, and it wants the phone awake too. Leaving the room does it.
        content.onAppear { Platform.keepAwake(true) }
    }
}
