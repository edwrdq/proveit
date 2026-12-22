import SwiftUI

// What the shared code needs from the system it runs on.

#if os(iOS)
typealias Picture = UIImage

@MainActor
enum Platform {
    /// Off the screen, where iOS allows no camera.
    static var isAsleep: Bool { UIApplication.shared.applicationState == .background }
    static func keepAwake(_ on: Bool) { UIApplication.shared.isIdleTimerDisabled = on }
    static func open(_ url: URL) { UIApplication.shared.open(url) }
    /// The least height of a word to press: what Apple asks for under a finger.
    static func line(_: CGFloat) -> CGFloat { 44 }
    static func tap() { UIImpactFeedbackGenerator(style: .medium).impactOccurred() }

    /// Asks iOS for a little more time, in case the person leaves the app now.
    static func finishing() -> Work { Work(id: UIApplication.shared.beginBackgroundTask()) }

    @MainActor
    struct Work {
        fileprivate let id: UIBackgroundTaskIdentifier
        func done() { UIApplication.shared.endBackgroundTask(id) }
    }
}

extension Image {
    init(picture: Picture) { self.init(uiImage: picture) }
}
#else
import ProveitCore

typealias Picture = NSImage

@MainActor
enum Platform {
    /// A Mac app goes on behind other windows.
    static let isAsleep = false
    private static var awake: NSObjectProtocol?

    /// Keeps the screen on, and macOS from slowing the app down behind other windows.
    static func keepAwake(_ on: Bool) {
        if on, awake == nil {
            awake = ProcessInfo.processInfo.beginActivity(options: [.userInitiated, .idleDisplaySleepDisabled], reason: "filming")
        } else if !on, let old = awake {
            ProcessInfo.processInfo.endActivity(old)
            awake = nil
        }
    }

    static func open(_ url: URL) { NSWorkspace.shared.open(url) }
    /// A mouse needs no more than the design has.
    static func line(_ unit: CGFloat) -> CGFloat { 44 * unit }
    static func tap() {}

    /// Quitting waits for this.
    static func finishing() -> Work {
        Work(id: ProcessInfo.processInfo.beginActivity(options: [.userInitiated, .suddenTerminationDisabled], reason: "making a video"))
    }

    @MainActor
    struct Work {
        fileprivate let id: NSObjectProtocol
        func done() { ProcessInfo.processInfo.endActivity(id) }
    }
}

extension Image {
    init(picture: Picture) { self.init(nsImage: picture) }
}

/// A Mac has no Live Activity. The corner timer is there instead.
@MainActor
enum Activities {
    static func show(_: Session, tag _: String?) {}
    static func end() {}
}
#endif
