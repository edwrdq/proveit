import ActivityKit
import Foundation
import ProveitCore

/// Starts, updates and ends the Live Activity to match a session.
///
/// @MainActor: everything here runs on the main thread, checked by the compiler.
@MainActor
enum Activities {
    static func show(_ session: Session, tag: String?, now: Date = .now) {
        let state = state(session, tag: tag, now: now)
        // When a timer hits zero the system marks this stale and draws "done",
        // even though the app is asleep.
        let content = ActivityContent(state: state, staleDate: session.timerEnd)
        let live = Activity<SessionActivity>.activities.first { $0.activityState == .active || $0.activityState == .stale }
        if let id = live?.id {
            // Looked up again inside, because an Activity may not cross threads.
            Task.detached {
                await Activity<SessionActivity>.activities.first { $0.id == id }?.update(content)
            }
        } else if ActivityAuthorizationInfo().areActivitiesEnabled {
            // Only possible while the app is on screen. Failing just means none is shown.
            _ = try? Activity.request(attributes: SessionActivity(), content: content)
        }
    }

    static func end() {
        // By ID, so that a session started right after this one keeps its own.
        let ids = Set(Activity<SessionActivity>.activities.map(\.id))
        Task.detached {
            for activity in Activity<SessionActivity>.activities where ids.contains(activity.id) {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    /// iOS cannot run our code while we are away, so it can only count one way
    /// from one moment. A pomodoro changes direction again and again: it shows the
    /// whole running time instead.
    static func state(_ session: Session, tag: String?, now: Date) -> SessionActivity.ContentState {
        let running = session.running(at: now)
        let down = session.plan.mode == .timer
        let shown = down ? session.reading(at: now).shown : running
        return .init(
            anchor: session.timerEnd ?? now.addingTimeInterval(-running), countsDown: down,
            frozen: session.isPaused ? shown : nil, tag: tag)
    }
}
