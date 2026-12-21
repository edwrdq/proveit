import ActivityKit
import Foundation

/// What the Live Activity shows. The app fills it in and the widget extension,
/// a separate small program, draws it. This file is compiled into both.
struct SessionActivity: ActivityAttributes {
    /// The part that can change while the activity is up.
    struct ContentState: Codable, Hashable {
        /// Counting up: when the clock would have read zero, with pauses taken
        /// out. Counting down: when it reaches zero.
        var anchor: Date
        var countsDown: Bool
        /// Set while paused: the time to show, standing still.
        var frozen: TimeInterval?
        var tag: String?
    }
}
