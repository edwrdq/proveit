import Foundation
import ProveitCore
import Testing
@preconcurrency import WebRTC
@testable import proveit

struct LineTests {
    /// Collects what a line reports. An actor lets one caller in at a time, like a
    /// struct with a mutex.
    private actor Seen {
        var candidates: [CallNote.Candidate] = [], connected = false
        func add(_ e: Line.Event) {
            switch e {
            case .found(let c): candidates.append(c)
            case .connected: connected = true
            default: break
            }
        }
    }

    /// Two real connections in one app, with the notes carried over as text.
    @Test(.timeLimit(.minutes(1))) func twoLinesConnect() async throws {
        #if os(iOS)
        // No sound: the test must not ask for the microphone.
        RTCAudioSession.sharedInstance().useManualAudio = true
        #endif
        let factory = RTCPeerConnectionFactory()
        let track = factory.audioTrack(with: factory.audioSource(with: nil), trackId: "voice")
        let a = Seen(), b = Seen()
        let ann = Line(factory, nil, track) { e in Task { await a.add(e) } }
        let ben = Line(factory, nil, track) { e in Task { await b.add(e) } }
        func carried(_ sdp: String?, _ offer: Bool) throws -> String {
            let sdp = try #require(sdp)
            let note = try #require(CallNote(text: CallNote(id: "1", call: "2", offer: offer, sdp: sdp).text))
            return note.sdp
        }
        let offer = try carried(await ann.offer(), true)
        let answer = try carried(await ben.answer(offer), false)
        let accepted = await ann.accept(answer)
        #expect(accepted)
        var fromA = 0, fromB = 0
        while true {
            let both = await [a.connected, b.connected]
            if both == [true, true] { break }
            let x = await a.candidates, y = await b.candidates
            ben.add(Array(x[fromA...])); ann.add(Array(y[fromB...]))
            (fromA, fromB) = (x.count, y.count)
            try await Task.sleep(for: .milliseconds(100))
        }
        #expect(fromA > 0)
        ann.close(); ben.close()
    }
}
