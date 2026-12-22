import Foundation

/// The server's answers, as described in server/README.md. Fields that are
/// missing in an answer make decoding fail, unless they are optional.
struct Person: Codable, Hashable, Identifiable {
    let id: String
    let username: String
}

struct Me: Codable, Equatable {
    let id: String
    var username: String
    var email: String
    var code: String
    var showsWorking: Bool
    var refusesNudges: Bool
    var usedBytes: Double
    var totalBytes: Double
    var blocked: [Person]
}

struct Feed: Codable, Equatable {
    struct Group: Codable, Hashable, Identifiable {
        let id: String, name: String, owner: String, code: String
        let members: [Person]
    }

    struct Share: Codable, Hashable, Identifiable {
        let id: String
        let by: Person
        let session: String? // only on my own
        let startedAt: Double
        let day: String
        let length: Double
        let tag: String
        let ready: Bool
        let kudos: Int
        let gaveKudos: Bool
        let friends: [String]
        let groups: [String]
    }

    struct Working: Codable, Hashable, Identifiable {
        let by: Person
        let tag: String
        let paused: Bool
        let running: Double
        var id: String { by.id }
    }

    struct Nudge: Codable, Hashable, Identifiable { let id: String; let from: Person }
    struct Kudos: Codable, Hashable, Identifiable { let id: String; let from: Person; let share: String }

    var friends: [Person] = []
    var asking: [Person] = []
    var asked: [Person] = []
    var groups: [Group] = []
    var working: [Working] = []
    var shares: [Share] = []
    var mine: [Share] = []
    var nudges: [Nudge] = []
    var kudos: [Kudos] = []

    func share(_ id: String) -> Share? { shares.first { $0.id == id } ?? mine.first { $0.id == id } }
}

struct Links: Codable { let video: URL; let still: URL }
