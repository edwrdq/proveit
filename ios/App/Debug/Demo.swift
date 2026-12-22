import ProveitCore
import SwiftUI

#if DEBUG

/// Fills the app with made-up sessions so that CI can photograph every screen:
/// launch with `-demo history`. The pictures come from design/screens/images on
/// the computer running the simulator. Not in release builds.
@MainActor
struct Demo {
    let name: String
    let images: URL

    static var requested: Demo? {
        let args = CommandLine.arguments
        guard let i = args.firstIndex(of: "-demo"), i + 2 < args.count else { return nil }
        return Demo(name: args[i + 1], images: URL(filePath: args[i + 2]))
    }

    static var period: Period { requested.flatMap { Period(rawValue: $0.name) } ?? .week }
    static var dimmed: Bool { requested?.name == "dimmed" }

    func model() -> AppModel {
        let files = Files(root: URL.temporaryDirectory.appending(path: "demo-\(newID())"))
        let store = try! Store(path: ":memory:")
        let now = Date.now
        var ids: [String: String] = [:]
        for (i, name) in ["chem", "compiler", "reading", "essay"].enumerated() {
            ids[name] = try! store.addTag(name, now: now + Double(i))!.id
        }

        // The week of the reference: mon to sun, and one busy month before it.
        let calendar = Calendar.current
        let monday = calendar.dateInterval(of: .weekOfYear, for: now)!.start
        let shift = name == "history" ? -7 : 0 // a full week lies in the past
        func add(_ day: Int, _ minutes: Double, _ tag: String) -> Session {
            let start = calendar.date(byAdding: .day, value: day, to: monday)!.addingTimeInterval(9 * 3600)
            var s = Session(tagID: ids[tag], plan: .stopwatch, now: start, calendar: calendar)
            s.endedAt = start + minutes * 60
            try! store.save(s, now: now)
            try! files.prepare(s.id)
            fake(s, files)
            return s
        }
        var last: Session?
        for (day, minutes) in [(0, 125.0), (1, 50), (3, 190), (4, 75), (6, 84)] { last = add(day + shift, minutes, "chem") }
        for day in stride(from: -40, to: -8, by: 1) where day % 3 != 0 { _ = add(day, Double(30 + (day * day) % 170), "essay") }

        let model = AppModel(files: files, store: store)
        model.choose { $0.tagID = ids["chem"] }
        switch name {
        case "recording", "dimmed": model.show(.recording, face: .init(hours: "1", minutes: "24"))
        case "paused": model.show(.recording, face: .init(hours: "12", minutes: "59", paused: true))
        case "finished": model.show(.finished(last!))
        case "share": model.show(.finished(last!)); model.sharing = last
        case "leftover": model.show(.leftover(last!))
        case "history", "month", "all": model.path = [.history]
        case "day": model.path = [.history, .day(last!.day)]
        case "look": model.path = [.look]
        default: break
        }
        return model
    }

    private func fake(_ s: Session, _ files: Files) {
        let clip = images.appending(path: "clip.png")
        try? Film.jpeg(Film.sheet([clip]), to: files.sheet(s.id))
        try? Film.jpeg(Film.thumbnail(clip, longest: 1440), to: files.still(s.id))
        try? FileManager.default.removeItem(at: files.frames(s.id))
        try? FileManager.default.copyItem(at: images.appending(path: "demo.mp4"), to: files.video(s.id))
    }
}
#else
enum Demo {
    static let period = Period.week
    static let dimmed = false
}
#endif
