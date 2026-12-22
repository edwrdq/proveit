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
        _ = await model?.camera.ready()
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
        if model?.stage == .home { Platform.keepAwake(false) }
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
