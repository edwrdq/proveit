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

    /// Tells scripts/simulator-screenshots that the screen is there. A simulator
    /// can write to the disk of the computer it runs on.
    /// On a Mac it also says which window to photograph.
    static func ready(_ window: Int = 0) {
        if requested != nil { try? Data("\(window)".utf8).write(to: URL(filePath: "/tmp/proveit-ready")) }
    }

    static var running: Bool { requested != nil }
    static var period: Period { requested.flatMap { Period(rawValue: $0.name) } ?? .week }
    static var offset: Int { requested?.name == "history" ? -1 : 0 } // last week is full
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
        var first: Session?
        func add(_ day: Int, _ minutes: Double, _ tag: String) -> Session {
            let start = calendar.date(byAdding: .day, value: day, to: monday)!.addingTimeInterval(9 * 3600)
            var s = Session(tagID: ids[tag], plan: .stopwatch, now: start, calendar: calendar)
            s.endedAt = start + minutes * 60
            try! store.save(s, now: now)
            try! files.prepare(s.id)
            fake(s, files, like: first)
            first = first ?? s
            return s
        }
        var last: Session?
        for (day, minutes) in [(0, 125.0), (1, 50), (3, 190), (4, 75), (6, 84)] { last = add(day + shift, minutes, "chem") }
        for day in stride(from: -40, to: -8, by: 1) where day % 3 != 0 { _ = add(day, Double(30 + (day * day) % 170), "essay") }

        let model = AppModel(files: files, store: store, demo: true)
        model.choose { $0.tagID = ids["chem"] }
        switch name {
        case "recording", "dimmed": model.show(.recording, face: .init(hours: "1", minutes: "24"))
        #if os(macOS)
        case "corner":
            model.show(.recording, face: .init(hours: "1", minutes: "24"))
            model.small = true
        #endif
        case "paused": model.show(.recording, face: .init(hours: "12", minutes: "59", paused: true))
        case "finished": model.show(.finished(last!))
        case "share": model.show(.finished(last!)); model.sharing = last
        case "leftover": model.show(.leftover(last!))
        case "history", "month", "all": model.path = [.history]
        case "day": model.path = [.history, .day(last!.day)]
        case "look": model.path = [.look]
        case "remind":
            model.remind { $0 = Reminder(weekdays: [2, 3, 4, 5, 6]) }
            model.path = [.remind]
        case "signin": model.path = [.friends]
        case "friends", "person", "group", "shared", "me", "add", "audience", "news", "joining", "together", "room", "voice", "talking", "countdown": people(model, last!)
        default: break
        }
        return model
    }

    private func people(_ model: AppModel, _ mine: Session) {
        let ann = Person(id: "ann", username: "ann"), ben = Person(id: "ben", username: "ben")
        let cat = Person(id: "cat", username: "cat"), me = Person(id: "me", username: "edwrdq")
        func share(_ id: String, _ by: Person, _ minutes: Double, _ tag: String, _ kudos: Bool = false) -> Feed.Share {
            Feed.Share(id: id, by: by, session: by == me ? mine.id : nil, startedAt: 0, day: mine.day, length: minutes * 60, tag: tag,
                       ready: true, kudos: 2, gaveKudos: kudos, friends: [], groups: ["g"])
        }
        var feed = Feed()
        feed.friends = [ann, ben, cat]
        feed.asking = [Person(id: "dan", username: "dan")]
        feed.groups = [.init(id: "g", name: "library", owner: "me", code: "k7mq2xwa", members: [me, ann, cat])]
        feed.working = [.init(by: ann, tag: "chem", paused: false, running: 5040), .init(by: cat, tag: "", paused: true, running: 1500)]
        feed.shares = [share("s1", ben, 190, "essay", true), share("s2", ann, 84, "chem"), share("s3", cat, 50, "reading")]
        feed.mine = [share("s4", me, 84, "chem")]
        for s in feed.shares + feed.mine {
            model.account.stills.setObject(Picture(contentsOfFile: images.appending(path: "clip.png").path)!, forKey: s.id as NSString)
        }
        model.account.pretend(Me(id: "me", username: "edwrdq", email: "edwrdq@example.com", code: "p4xk9rtm", showsWorking: name == "me",
                                 refusesNudges: false, usedBytes: 42e6, totalBytes: 500e6, blocked: []), feed)
        switch name {
        case "person": model.path = [.friends, .person("ben")]
        case "group": model.path = [.friends, .group("g")]
        case "joining", "room", "voice", "talking", "countdown":
            var room = Room(id: "r", mode: .timer, work: 50, rest: 0, started: false, startsIn: nil, left: nil, here: name != "joining", people: name == "joining" ? [ann] : [me, ann, cat])
            if name == "voice" { room.voice = ["ann": "on", "cat": "muted"] }
            feed.groups[0].room = room
            model.account.pretend(model.account.me, feed)
            if name != "joining" { model.together.pretend(room) }
            if name == "countdown" { model.countDown(true) }
            if name == "voice" || name == "talking" { model.voice.pretend([ann, cat]) }
            if name == "talking" { return model.show(.recording, face: .init(hours: "0", minutes: "24")) }
            model.path = [.friends, .group("g")] + (["room", "voice"].contains(name) ? [.room("g")] : [])
        case "together": model.path = [.friends, .group("g"), .together("g")]
        case "shared": model.path = [.friends, .share("s1")]
        case "me": model.path = [.friends, .settings]
        case "add": model.path = [.friends, .addFriend]
        case "news": model.pretendNews()
        case "audience":
            model.show(.finished(mine))
            #if os(iOS)
            model.sharing = mine
            #else
            model.show(.home)
            model.path = [.audience(mine.id)]
            #endif
        default: model.path = [.friends]
        }
    }

    /// The pictures are made for the first session and copied for the others:
    /// making them takes long in CI's slow simulators.
    private func fake(_ s: Session, _ files: Files, like first: Session?) {
        if let first {
            try! FileManager.default.copyItem(at: files.still(first.id), to: files.still(s.id))
        } else {
            #if os(iOS)
            let clip = images.appending(path: "clip.png")
            #else
            let clip = images.appending(path: "d_clip.png")
            #endif
            try! Film.jpeg(Film.thumbnail(clip, longest: 1600), to: files.still(s.id))
        }
        try? FileManager.default.removeItem(at: files.frames(s.id))
        try? FileManager.default.copyItem(at: images.appending(path: "demo.mp4"), to: files.video(s.id))
    }
}
#else
enum Demo {
    static func ready() {}
    static let running = false
    static let period = Period.week
    static let offset = 0
    static let dimmed = false
}
#endif
