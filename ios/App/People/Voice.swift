import AVFoundation
import ProveitCore
import SwiftUI
@preconcurrency import WebRTC

/// Voice chat in a room, from phone to phone. The server only passes on how to
/// connect. Nothing is recorded, and the video has no sound.
@MainActor
@Observable
final class Voice {
    private(set) var isOn = false
    private(set) var isMuted = false
    /// Who is connected, and so can really be heard.
    private(set) var hears: [Person] = []
    /// Why it did not work, in a few words.
    private(set) var problem: String?

    private struct Talker: Decodable {
        let id: String, username: String, call: String
        let note: String?
    }
    private struct Answer: Decodable { let people: [Talker]; let relay: Line.Relay? }
    private struct Call { let id: String; let line: Line; var note: CallNote?; var found: [CallNote.Candidate] = [] }

    private let account: Account
    @ObservationIgnored private var group = ""
    @ObservationIgnored private var word = "" // new each time, so the others notice
    @ObservationIgnored private var asking: Task<Void, Never>?
    @ObservationIgnored private var board = Switchboard(me: "", call: "")
    @ObservationIgnored private var calls: [String: Call] = [:]
    @ObservationIgnored private var people: [Person] = []
    @ObservationIgnored private var relay: Line.Relay?
    @ObservationIgnored private var sent: [String: String] = [:]
    @ObservationIgnored private var factory: RTCPeerConnectionFactory?
    @ObservationIgnored private var track: RTCAudioTrack?

    init(account: Account) { self.account = account }

    private var path: String { "/api/proveit/groups/\(group)/room/voice" }

    func toggle(_ group: String) async {
        if isOn { return hangUp() }
        problem = nil
        guard await AVAudioApplication.requestRecordPermission() else { return problem = "allow the microphone in settings" }
        guard !isOn, let me = account.me?.id else { return }
        self.group = group
        word = newID()
        board = Switchboard(me: me, call: word)
        isMuted = false
        isOn = true
        do {
            let first = try await ask(relay: true)
            guard isOn else { return } // off again meanwhile
            relay = first.relay
            prepare()
            asking = Task { [word] in await keepAsking(word) }
        } catch {
            isOn = false
            problem = (error as? ServerError)?.message ?? "did not work"
        }
    }

    func mute() {
        isMuted.toggle()
        track?.isEnabled = !isMuted // the others get silence
    }

    /// `tell` is false when the seat is given up anyway.
    func hangUp(tell: Bool = true) {
        problem = nil
        guard isOn else { return }
        isOn = false
        asking?.cancel()
        asking = nil
        for call in calls.values { call.line.close() }
        calls = [:]
        hears = []
        people = []
        sent = [:]
        // Without these the microphone is off and other apps get the sound back.
        track = nil
        factory = nil
        if tell { Task { [path] in try? await account.ask { try await $0.call("DELETE", path) } } }
    }

    private func prepare() {
        #if os(iOS)
        let audio = RTCAudioSessionConfiguration.webRTC()
        // Music from another app plays on. Without headphones, the speaker is used and not the earpiece.
        audio.categoryOptions = [.mixWithOthers, .defaultToSpeaker, .allowBluetoothHFP]
        RTCAudioSessionConfiguration.setWebRTC(audio)
        #endif
        let factory = RTCPeerConnectionFactory()
        track = factory.audioTrack(with: factory.audioSource(with: nil), trackId: "voice")
        track?.isEnabled = !isMuted
        self.factory = factory
    }

    private func ask(relay: Bool = false) async throws -> Answer {
        var body: [String: JSON] = ["call": .string(word), "muted": .bool(isMuted)]
        if relay { body["relay"] = .bool(true) }
        let notes = calls.compactMapValues { call in
            call.note.map { note in
                var note = note
                note.candidates = call.found
                return note.text
            }
        }
        // The server keeps the old ones, so they travel only when something is new.
        if notes != sent { body["notes"] = .map(notes) }
        let path = path
        let answer: Answer = try await account.ask { [body] in try await $0.ask("POST", path, body) }
        sent = notes
        return answer
    }

    /// `call` tells this round from a later one, in case voice was turned off and on.
    private func keepAsking(_ call: String) async {
        while !Task.isCancelled {
            var wait = 3.0
            do {
                let answer = try await ask()
                guard isOn, word == call else { return }
                people = answer.people.map { Person(id: $0.id, username: $0.username) }
                let peers = answer.people.map { Switchboard.Peer(id: $0.id, call: $0.call, note: $0.note.flatMap(CallNote.init)) }
                let steps = board.take(peers, now: .now)
                for step in steps {
                    await perform(step)
                    guard isOn, word == call else { return }
                }
                refresh()
                // A new note should not wait.
                wait = !steps.isEmpty ? 0.2 : board.isConnecting(peers) ? 1 : 3
            } catch let error as ServerError where error.status == 404 || error.isSignedOut {
                // The room is over, or we are out of the group.
                if isOn, word == call { hangUp(tell: false) }
                return
            } catch {} // no connection: those who are connected still hear each other
            try? await Task.sleep(for: .seconds(wait))
        }
    }

    private func perform(_ step: Switchboard.Step) async {
        switch step {
        case .hangUp(let peer):
            calls.removeValue(forKey: peer)?.line.close()
        case .offer(let peer, let id, let call):
            guard let line = open(peer, id) else { return }
            if let sdp = await line.offer() { write(peer, CallNote(id: id, call: call, offer: true, sdp: sdp)) }
        case .answer(let peer, let offer):
            guard let line = open(peer, offer.id) else { return }
            if let sdp = await line.answer(offer.sdp) { write(peer, CallNote(id: offer.id, call: "", offer: false, sdp: sdp)) }
        case .accept(let peer, let answer):
            if let line = calls[peer]?.line, await !line.accept(answer.sdp) { board.changed(peer, answer.id, connected: false, gaveUp: true, now: .now) }
        case .add(let peer, let candidates):
            calls[peer]?.line.add(candidates)
        }
    }

    private func write(_ peer: String, _ note: CallNote) {
        if calls[peer]?.id == note.id { calls[peer]!.note = note }
    }

    private func open(_ peer: String, _ id: String) -> Line? {
        guard let factory, let track else { return nil }
        let line = Line(factory, relay, track) { [weak self] event in
            // From the library's thread to the main one.
            Task { @MainActor in self?.happened(peer, id, event) }
        }
        calls[peer] = Call(id: id, line: line)
        return line
    }

    private func happened(_ peer: String, _ id: String, _ event: Line.Event) {
        guard isOn, calls[peer]?.id == id else { return }
        switch event {
        case .found(let candidate): calls[peer]!.found.append(candidate)
        case .connected: board.changed(peer, id, connected: true, now: .now)
        case .lost: board.changed(peer, id, connected: false, now: .now)
        case .failed: board.changed(peer, id, connected: false, gaveUp: true, now: .now)
        }
        refresh()
    }

    private func refresh() {
        let connected = board.connected, new = people.filter { connected.contains($0.id) }
        if new != hears { hears = new }
    }

    #if DEBUG
    func pretend(_ people: [Person]) { isOn = true; hears = people }
    #endif
}

/// `voice`, circled while it is on, and `mute` next to it.
struct VoiceWords: View {
    let group: String
    let unit: CGFloat
    var color = Palette.ink
    /// On the recording screen they stand at the right edge, so `mute` goes first.
    var fromTheRight = false
    @Environment(AppModel.self) private var model

    var body: some View {
        let voice = model.voice
        HStack(spacing: 32 * unit) {
            if fromTheRight { mute }
            Button { Task { await voice.toggle(group) } } label: { word("voice") }
                .background { PenCircle(size: .small, shape: 1, shown: voice.isOn, scale: unit, color: color) }
                .accessibilityAddTraits(voice.isOn ? .isSelected : [])
            if !fromTheRight { mute }
        }
        .buttonStyle(.plain)
        .foregroundStyle(color)
        .dynamicTypeSize(...DynamicTypeSize.xxLarge) // one line between other things
        .fixedSize()
    }

    @ViewBuilder private var mute: some View {
        if model.voice.isOn { Button { model.voice.mute() } label: { word(model.voice.isMuted ? "unmute" : "mute") } }
    }

    private func word(_ text: String) -> some View {
        Text(text).font(.words(24 * unit)).contentShape(Rectangle().inset(by: -10))
    }
}
