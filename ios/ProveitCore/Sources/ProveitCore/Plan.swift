import Foundation

/// How a session runs: which mode, and its lengths in minutes.
///
/// A struct is copied when assigned, as in Go. Codable is the counterpart of
/// Go's json tags, written by the compiler. Sendable marks a type as safe to
/// hand to another thread, which the compiler checks.
public struct Plan: Codable, Hashable, Sendable {
    public enum Mode: String, Codable, CaseIterable, Sendable {
        case stopwatch, timer, pomodoro
    }

    public var mode: Mode
    /// Length of a timer, or of one pomodoro work block. 0 for a stopwatch.
    public var workMinutes: Int
    /// Length of a pomodoro break. 0 otherwise.
    public var breakMinutes: Int

    public static let stopwatch = Plan(mode: .stopwatch, workMinutes: 0, breakMinutes: 0)

    public static func timer(_ minutes: Int = Defaults.timerMinutes) -> Plan {
        Plan(mode: .timer, workMinutes: max(1, minutes), breakMinutes: 0)
    }

    public static func pomodoro(
        _ work: Int = Defaults.pomodoroWorkMinutes, _ rest: Int = Defaults.pomodoroBreakMinutes
    ) -> Plan {
        Plan(mode: .pomodoro, workMinutes: max(1, work), breakMinutes: max(1, rest))
    }

    var work: TimeInterval { TimeInterval(workMinutes * 60) }
    var rest: TimeInterval { TimeInterval(breakMinutes * 60) }
}
