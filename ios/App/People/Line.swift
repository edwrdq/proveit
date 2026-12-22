import Foundation
import ProveitCore
// @preconcurrency: the library is older than Swift's thread checks. It is safe to
// call from any thread, and it calls back on one of its own.
@preconcurrency import WebRTC

/// The connection to one other phone, in WebRTC's terms. Who calls whom is
/// decided in ProveitCore's Switchboard.
final class Line: NSObject, RTCPeerConnectionDelegate, @unchecked Sendable {
    enum Event: Sendable {
        case found(CallNote.Candidate)
        case connected, lost, failed
    }

    /// Addresses and a password for the relay, from the server.
    struct Relay: Decodable, Sendable {
        let urls: [String]
        let username: String, password: String
    }

    private var connection: RTCPeerConnection? // set once, in init
    private let event: @Sendable (Event) -> Void
    private static let plain = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)

    init(_ factory: RTCPeerConnectionFactory, _ relay: Relay?, _ track: RTCAudioTrack, event: @escaping @Sendable (Event) -> Void) {
        self.event = event
        super.init()
        let c = RTCConfiguration()
        c.sdpSemantics = .unifiedPlan
        c.bundlePolicy = .maxBundle
        c.continualGatheringPolicy = .gatherContinually // finds its way again when wifi turns into 5G
        c.shouldPruneTurnPorts = true
        if let relay { c.iceServers = [RTCIceServer(urlStrings: relay.urls, username: relay.username, credential: relay.password)] }
        connection = factory.peerConnection(with: c, constraints: Self.plain, delegate: self)
        connection?.add(track, streamIds: ["voice"])
    }

    func close() { connection?.close() }

    func offer() async -> String? {
        guard let connection else { return nil }
        return await describe { connection.offer(for: Self.plain, completionHandler: $0) }
    }

    func answer(_ sdp: String) async -> String? {
        guard let connection, await take(.offer, sdp) else { return nil }
        return await describe { connection.answer(for: Self.plain, completionHandler: $0) }
    }

    func accept(_ sdp: String) async -> Bool { await take(.answer, sdp) }

    func add(_ candidates: [CallNote.Candidate]) {
        for c in candidates {
            // One that does not work is not worth a word: there are others.
            connection?.add(RTCIceCandidate(sdp: c.sdp, sdpMLineIndex: c.line, sdpMid: c.mid)) { @Sendable _ in }
        }
    }

    // withCheckedContinuation turns a callback into something to await, like
    // receiving from a channel that the callback sends to.

    private func take(_ type: RTCSdpType, _ sdp: String) async -> Bool {
        guard let connection else { return false }
        return await withCheckedContinuation { done in
            connection.setRemoteDescription(RTCSessionDescription(type: type, sdp: sdp)) { @Sendable error in done.resume(returning: error == nil) }
        }
    }

    private func describe(_ ask: (@escaping @Sendable (RTCSessionDescription?, (any Error)?) -> Void) -> Void) async -> String? {
        await withCheckedContinuation { done in
            ask { [connection] description, _ in
                guard let connection, let description else { return done.resume(returning: nil) }
                let sdp = description.sdp
                connection.setLocalDescription(description) { @Sendable error in done.resume(returning: error == nil ? sdp : nil) }
            }
        }
    }

    // MARK: what WebRTC reports

    func peerConnection(_: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        event(.found(.init(sdp: candidate.sdp, mid: candidate.sdpMid, line: candidate.sdpMLineIndex)))
    }

    func peerConnection(_: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        switch newState {
        case .connected: event(.connected)
        case .disconnected: event(.lost)
        case .failed: event(.failed)
        default: break
        }
    }

    // Required, but of no interest here.
    func peerConnection(_: RTCPeerConnection, didChange _: RTCSignalingState) {}
    func peerConnection(_: RTCPeerConnection, didChange _: RTCIceConnectionState) {}
    func peerConnection(_: RTCPeerConnection, didChange _: RTCIceGatheringState) {}
    func peerConnection(_: RTCPeerConnection, didAdd _: RTCMediaStream) {}
    func peerConnection(_: RTCPeerConnection, didRemove _: RTCMediaStream) {}
    func peerConnection(_: RTCPeerConnection, didRemove _: [RTCIceCandidate]) {}
    func peerConnection(_: RTCPeerConnection, didOpen _: RTCDataChannel) {}
    func peerConnectionShouldNegotiate(_: RTCPeerConnection) {}
}
