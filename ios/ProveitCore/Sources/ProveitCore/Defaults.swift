import Foundation

/// Defaults that may still change, plus the numbers that shape a video.
/// Change them here and nowhere else.
public enum Defaults {
    public static let timerMinutes = 50
    public static let pomodoroWorkMinutes = 25
    public static let pomodoroBreakMinutes = 5

    public static let secondsPerFrame: TimeInterval = 5
    public static let framesPerSecond = 30

    /// Keep filming during pomodoro breaks. Break time never counts either way.
    public static let filmsDuringBreaks = true
}
