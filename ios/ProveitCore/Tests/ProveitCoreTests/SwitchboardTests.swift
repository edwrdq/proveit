import Foundation
import Testing
@testable import ProveitCore

/// Two or more phones and a server that only passes notes on, as the real one does.
private struct World {
    struct Phone { var board: Switchboard; var call: String; var notes: [String: CallNote] = [:]; var log: [Switchboard.Step] = [] }
    var phones: [String: Phone] = [:]
    var now = Date(timeIntervalSince1970: 0)

    mutating func join(_ id: String, call: String) { phones[id] = Phone(board: Switchboard(me: id, call: call), call: call) }

    /// One request of one phone. Returns what it did.
    @discardableResult
    mutating func ask(_ me: String) -> [Switchboard.Step] {
        let peers = phones.filter { $0.key != me }.sorted { $0.key < $1.key }
            .map { Switchboard.Peer(id: $0.key, call: $0.value.call, note: $0.value.notes[me]) }
        let steps = phones[me]!.board.take(peers, now: now)
        for step in steps {
            switch step {
            case .hangUp(let p): phones[me]!.notes[p] = nil
            case .offer(let p, let id, let call): phones[me]!.notes[p] = CallNote(id: id, call: call, offer: true, sdp: "offer")
            case .answer(let p, let note):
                phones[me]!.notes[p] = CallNote(id: note.id, call: peers.first { $0.id == p }!.call, offer: false, sdp: "answer")
            case .accept, .add: break
            }
        }
        phones[me]!.log += steps
        now += 1
        return steps
    }

    mutating func connect(_ a: String, _ b: String, _ on: Bool = true, gaveUp: Bool = false) {
        for (x, y) in [(a, b), (b, a)] {
            if let id = phones[x]!.notes[y]?.id { phones[x]!.board.changed(y, id, connected: on, gaveUp: gaveUp, now: now) }
        }
    }
}

struct SwitchboardTests {
    private func pair() -> World {
        var w = World()
        w.join("ann", call: "1")
        w.join("ben", call: "2")
        return w
    }

    @Test func onlyOneOfTwoOffersAndEachStepHappensOnce() {
        var w = pair()
        #expect(w.ask("ben").isEmpty)
        guard case .offer("ben", let id, "2") = w.ask("ann").first else { Issue.record("no offer"); return }
        #expect(w.ask("ann").isEmpty)
        guard case .answer("ann", let note) = w.ask("ben").first else { Issue.record("no answer"); return }
        #expect(note.id == id)
        #expect(w.ask("ann") == [.accept("ben", w.phones["ben"]!.notes["ann"]!)])
        #expect(w.ask("ann").isEmpty && w.ask("ben").isEmpty)
        w.connect("ann", "ben")
        w.now += 1000
        #expect(w.ask("ann").isEmpty && w.phones["ann"]!.board.connected == ["ben"])
    }

    @Test func candidatesAreTakenOnceEach() {
        var w = pair()
        w.ask("ann")
        let one = CallNote.Candidate(sdp: "one", mid: "0", line: 0), two = CallNote.Candidate(sdp: "two", mid: nil, line: 0)
        w.phones["ann"]!.notes["ben"]!.candidates = [one]
        #expect(w.ask("ben").last == .add("ann", [one]))
        w.phones["ann"]!.notes["ben"]!.candidates = [one, two]
        #expect(w.ask("ben") == [.add("ann", [two])])
        #expect(w.ask("ben").isEmpty)
    }

    @Test func aDeadConnectionIsOfferedAgainAfterAWhile() {
        var w = pair()
        for who in ["ann", "ben", "ann"] { w.ask(who) }
        w.connect("ann", "ben")
        w.now += 100
        w.connect("ann", "ben", false)
        #expect(w.ask("ann").isEmpty) // it may come back by itself
        w.now += Switchboard.patience
        guard case .hangUp("ben")? = w.ask("ann").first, case .offer? = w.phones["ann"]!.log.last else { Issue.record("no new offer"); return }
        guard case .hangUp("ann")? = w.ask("ben").first, case .answer? = w.phones["ben"]!.log.last else { Issue.record("no new answer"); return }
        // Given up: right away.
        w.connect("ann", "ben", false, gaveUp: true)
        #expect(w.ask("ann").count == 2)
    }

    @Test func turningVoiceOffAndOnAgain() {
        for back in ["ann", "ben"] { // the one who offers, and the one who answers
            var w = pair()
            for who in ["ann", "ben", "ann"] { w.ask(who) }
            w.connect("ann", "ben")
            w.join(back, call: "3") // the other never heard that they were gone, and an old note is still there
            for _ in 0..<2 { for who in ["ben", "ann"] { w.ask(who) } }
            w.ask("ben"); w.ask("ann")
            let a = w.phones["ann"]!.notes["ben"], b = w.phones["ben"]!.notes["ann"]
            #expect(a?.id == b?.id && a != nil && b?.offer == false)
            guard case .accept? = w.phones["ann"]!.log.last else { Issue.record("not accepted: \(back)"); return }
        }
    }

    @Test func leavingHangsUp() {
        var w = pair()
        w.ask("ann"); w.ask("ben")
        w.phones["ann"] = nil
        #expect(w.ask("ben") == [.hangUp("ann")])
        #expect(w.ask("ben").isEmpty)
    }

    @Test func fourPeopleMakeSixConnections() {
        var w = World()
        for (i, who) in ["a", "b", "c", "d"].enumerated() { w.join(who, call: "\(i)") }
        for _ in 0..<3 { for who in ["d", "b", "a", "c"] { w.ask(who) } }
        let all = w.phones.values.flatMap(\.log)
        #expect(all.filter { if case .offer = $0 { true } else { false } }.count == 6)
        #expect(all.filter { if case .accept = $0 { true } else { false } }.count == 6)
        #expect(!all.contains { if case .hangUp = $0 { true } else { false } })
    }

    @Test func notesSurviveTheTrip() {
        var note = CallNote(id: "x", call: "c", offer: true, sdp: "v=0\r\n\"quoted\"")
        note.candidates = [.init(sdp: "candidate:1", mid: "0", line: 0)]
        #expect(CallNote(text: note.text) == note)
        #expect(CallNote(text: "nonsense") == nil)
    }
}
