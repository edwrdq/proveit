import ProveitCore
import SwiftUI

/// The room this phone is in. It asks the server every 2 seconds, which also
/// tells the others that we are still there, and starts the session on time.
/// It lives outside of the screens, so that changing the time does not leave.
@MainActor
@Observable
final class Together {
    private(set) var room: Room?
    /// When everybody starts, on this phone's clock.
    private(set) var startsAt: Date?

    private let account: Account
    @ObservationIgnored weak var model: AppModel?
    /// Set until the session ends, also while everybody works.
    private(set) var group: String?
    @ObservationIgnored private var asking: Task<Void, Never>?
    @ObservationIgnored private var starting: Task<Void, Never>?

    init(account: Account) { self.account = account }

    private func path(_ group: String) -> String { "/api/proveit/groups/\(group)/room" }

    private func body() -> [String: JSON] {
        guard let c = model?.choice else { return [:] }
        let plan = c.plan
        return ["mode": .string(plan.mode.rawValue), "work": .number(Double(plan.workMinutes)), "rest": .number(Double(plan.breakMinutes))]
    }

    /// Opens a room, or sits down in the one there is.
    func join(_ group: String) async throws {
        // Asked now, so that nothing stands in the way when it starts.
        _ = await Camera.allowed()
        _ = await model?.allowNotifications()
        let sent = Date.now
        let new: Room = try await account.ask { try await $0.ask("POST", self.path(group), self.body()) }
        self.group = group
        model?.path = [.friends, .group(group), .room(group)]
        take(new, sent: sent)
        asking?.cancel()
        asking = Task { await keepAsking(group) }
    }

    func change() async throws {
        guard let group else { return }
        let new: Room = try await account.ask { try await $0.ask("PATCH", self.path(group), self.body()) }
        room = new
    }

    func start() async throws {
        guard let group else { return }
        let sent = Date.now
        take(try await account.ask { try await $0.ask("POST", self.path(group) + "/start") }, sent: sent)
    }

    /// Also when the session ends: a room is over when everybody left.
    func leave() {
        stop()
        model?.voice.hangUp(tell: false)
        guard let group else { return }
        self.group = nil
        if model?.stage == .countdown { model?.countDown(false) }
        // Back to the group's page, from wherever this was.
        if let i = model?.path.firstIndex(of: .room(group)) { model?.path.removeSubrange(i...) }
        if model?.stage == .home { UIApplication.shared.isIdleTimerDisabled = false }
        Task { try? await account.ask { try await $0.call("DELETE", self.path(group)) } }
    }

    private func stop() {
        asking?.cancel()
        starting?.cancel()
        asking = nil
        starting = nil
        room = nil
        startsAt = nil
    }

    private struct Answer: Codable { let room: Room? }

    private func keepAsking(_ group: String) async {
        while !Task.isCancelled {
            // Swiping back is leaving too.
            if model?.stage == .home, model?.path.contains(.room(group)) == false { return leave() }
            let sent = Date.now
            // Without an answer, keep what we know: the start may be near.
            if let answer: Answer = try? await account.ask({ try await $0.get(self.path(group)) }), !Task.isCancelled {
                guard let new = answer.room, new.here else {
                    return leave()
                }
                take(new, sent: sent)
            }
            try? await Task.sleep(for: .seconds(2))
        }
    }

    private func take(_ new: Room, sent: Date) {
        room = new
        // A timer that has begun: in now, with what is left. A stopwatch the same.
        if new.started, new.left != nil || new.startsIn ?? 1 <= 0 { return go(new) }
        guard let startsIn = new.startsIn else { startsAt = nil; return }
        // The answer is as old as half the time it took.
        let half = Date.now.timeIntervalSince(sent) / 2
        let at = Date.now + startsIn / 1000 - half
        // The first answer counts, or the numbers would jump with the connection.
        if startsAt == nil || abs(at.timeIntervalSince(startsAt!)) > 1.5 { start(at: at) }
        if model?.stage == .home { model?.countDown(true) }
    }

    /// On its own, so that a slow answer from the server cannot hold it up.
    private func start(at moment: Date) {
        startsAt = moment
        starting?.cancel()
        starting = Task {
            try? await Task.sleep(for: .seconds(max(0, moment.timeIntervalSinceNow)))
            // Long past: the phone was asleep. The next answer says what is left.
            guard !Task.isCancelled, moment.timeIntervalSinceNow > -3, let room else { return }
            go(room)
        }
    }

    /// The seat is kept until the session ends.
    private func go(_ room: Room) {
        stop()
        model?.begin(room.plan)
    }

    #if DEBUG
    func pretend(_ room: Room) { self.room = room; group = "g" }
    #endif
}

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
        content.onAppear { UIApplication.shared.isIdleTimerDisabled = true }
    }
}

/// The ink button of these pages. What went wrong stands next to it.
private struct SolidWord: View {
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
