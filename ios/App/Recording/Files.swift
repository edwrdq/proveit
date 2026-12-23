import Foundation

/// Where each session's pictures live: one folder per session, on this phone only.
///
///     sessions/<id>/frames/000012.jpg   named by 5 second slot, so gaps are visible
///     sessions/<id>/video.mp4
///     sessions/<id>/still.jpg           slices of the session, also used for strips
struct Files: Sendable {
    let root: URL

    #if os(iOS)
    static let standard = Files(root: URL.applicationSupportDirectory)
    #else
    // On a Mac all apps share that folder.
    static let standard = Files(root: URL.applicationSupportDirectory.appending(path: "io.github.edwrdq.proveit"))
    #endif

    var database: URL { root.appending(path: "proveit.db") }

    func folder(_ session: String) -> URL { root.appending(path: "sessions/\(session)") }
    func frames(_ session: String) -> URL { folder(session).appending(path: "frames") }
    func video(_ session: String) -> URL { folder(session).appending(path: "video.mp4") }
    func still(_ session: String) -> URL { folder(session).appending(path: "still.jpg") }

    func frame(_ session: String, slot: Int) -> URL {
        frames(session).appending(path: String(format: "%06d.jpg", slot))
    }

    func prepare(_ session: String) throws {
        try FileManager.default.createDirectory(at: frames(session), withIntermediateDirectories: true)
    }

    /// In the order they were taken.
    func frameList(_ session: String) -> [URL] {
        let all = try? FileManager.default.contentsOfDirectory(at: frames(session), includingPropertiesForKeys: nil)
        return (all ?? []).filter { $0.pathExtension == "jpg" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    func lastSlot(_ session: String) -> Int {
        frameList(session).last.flatMap { Int($0.deletingPathExtension().lastPathComponent) } ?? -1
    }

    func exists(_ url: URL) -> Bool { FileManager.default.fileExists(atPath: url.path) }

    /// Every session that has a folder.
    func sessions() -> [String] {
        (try? FileManager.default.contentsOfDirectory(atPath: root.appending(path: "sessions").path)) ?? []
    }

    func delete(_ session: String) { try? FileManager.default.removeItem(at: folder(session)) }
}
