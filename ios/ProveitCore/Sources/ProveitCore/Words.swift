import Foundation

/// Times as the screens write them.
public enum Words {
    /// "1h 24m", "50m", "2h", and "40s" for under a minute.
    public static func length(_ t: TimeInterval) -> String {
        let s = Int(t), h = s / 3600, m = s / 60 % 60
        if h > 0 { return m > 0 ? "\(h)h \(m)m" : "\(h)h" }
        return m > 0 || s == 0 ? "\(m)m" : "\(s)s"
    }

    /// The big clock: hours and minutes, with minutes always two digits.
    /// Counting down rounds up, so a 50 minute timer starts at 0:50 and shows
    /// 0:01 until it is over.
    public static func clock(_ reading: Session.Reading) -> (hours: String, minutes: String) {
        let minutes = Int(reading.countsDown ? (reading.shown / 60).rounded(.up) : (reading.shown / 60).rounded(.down))
        return ("\(minutes / 60)", String(format: "%02d", minutes % 60))
    }
}
