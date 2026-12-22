import Foundation

/// What one phone tells another so that they can connect. It travels through the
/// server as text. `sdp` and the candidates come from WebRTC and mean nothing here.
public struct CallNote: Codable, Equatable, Sendable {
    public struct Candidate: Codable, Equatable, Sendable {
        public let sdp: String
        public let mid: String?
        public let line: Int32

        public init(sdp: String, mid: String?, line: Int32) {
            self.sdp = sdp
            self.mid = mid
            self.line = line
        }
    }

    /// One attempt at connecting. The answer carries the id of the offer.
    public let id: String
    /// Whose `call` this is meant for, so that an old note is not taken for a new one.
    public let call: String
    public let offer: Bool
    public let sdp: String
    /// Ways to reach the phone. More are added at the end as they are found.
    public var candidates: [Candidate] = []

    public init(id: String, call: String, offer: Bool, sdp: String) {
        self.id = id
        self.call = call
        self.offer = offer
        self.sdp = sdp
    }

    public var text: String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }

    public init?(text: String) {
        guard let note = try? JSONDecoder().decode(CallNote.self, from: Data(text.utf8)) else { return nil }
        self = note
    }
}

/// Decides who calls whom. It gets what the server says every few seconds and
/// returns what to do. Every answer is complete, so a lost one does no harm.
public struct Switchboard: Sendable {
    public struct Peer: Equatable, Sendable {
        public let id: String
        /// Changes when they turn voice off and on again.
        public let call: String
        public let note: CallNote?

        public init(id: String, call: String, note: CallNote?) {
            self.id = id
            self.call = call
            self.note = note
        }
    }

    public enum Step: Equatable, Sendable {
        case hangUp(String)
        /// Make an offer with this id, for the other's call.
        case offer(String, id: String, call: String)
        case answer(String, CallNote)
        case accept(String, CallNote)
        case add(String, [CallNote.Candidate])
    }

    private struct Line {
        let id: String, call: String
        var accepted: Bool
        var candidates = 0 // how many of theirs we have taken
        var connected = false
        var since: Date // of the last change
    }

    /// Long enough for a slow network, and to come back from a short gap.
    public static let patience: TimeInterval = 20

    private let me: String, call: String
    private var lines: [String: Line] = [:]

    public init(me: String, call: String) {
        self.me = me
        self.call = call
    }

    public var connected: Set<String> { Set(lines.filter(\.value.connected).keys) }
    /// Somebody is there but cannot be heard yet.
    public func isConnecting(_ peers: [Peer]) -> Bool { peers.contains { lines[$0.id]?.connected != true } }
    /// Whether this attempt is still the one that counts.
    public func isCurrent(_ peer: String, _ id: String) -> Bool { lines[peer]?.id == id }

    public mutating func take(_ peers: [Peer], now: Date) -> [Step] {
        var steps: [Step] = []
        for (id, line) in lines where !peers.contains(where: { $0.id == id && $0.call == line.call }) {
            lines[id] = nil
            steps.append(.hangUp(id))
        }
        for peer in peers {
            if me < peer.id {
                // Ours to offer.
                if let line = lines[peer.id], !line.connected, now.timeIntervalSince(line.since) >= Self.patience {
                    lines[peer.id] = nil
                    steps.append(.hangUp(peer.id))
                }
                guard let line = lines[peer.id] else {
                    let id = newID()
                    lines[peer.id] = Line(id: id, call: peer.call, accepted: false, since: now)
                    steps.append(.offer(peer.id, id: id, call: peer.call))
                    continue
                }
                guard let note = peer.note, !note.offer, note.id == line.id else { continue }
                if !line.accepted {
                    lines[peer.id]!.accepted = true
                    steps.append(.accept(peer.id, note))
                }
            } else {
                guard let note = peer.note, note.offer, note.call == call else { continue }
                if lines[peer.id]?.id != note.id {
                    if lines[peer.id] != nil { steps.append(.hangUp(peer.id)) }
                    lines[peer.id] = Line(id: note.id, call: peer.call, accepted: true, since: now)
                    steps.append(.answer(peer.id, note))
                }
            }
            if let taken = lines[peer.id]?.candidates, let all = peer.note?.candidates, all.count > taken {
                lines[peer.id]!.candidates = all.count
                steps.append(.add(peer.id, Array(all[taken...])))
            }
        }
        return steps
    }

    /// What WebRTC says about an attempt. `gaveUp`: do not wait before the next one.
    public mutating func changed(_ peer: String, _ id: String, connected: Bool, gaveUp: Bool = false, now: Date) {
        guard isCurrent(peer, id) else { return }
        if lines[peer]!.connected != connected { lines[peer]!.since = now }
        lines[peer]!.connected = connected
        if gaveUp { lines[peer]!.since = .distantPast }
    }
}
