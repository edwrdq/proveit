#if os(iOS)
import UIKit
#endif
import Foundation

/// A text log for testing on a real phone: battery, heat and what the camera did.
/// Compiled only when DIAGNOSTICS is set in project.yml. Remove that for release.
@MainActor
enum Diagnostics {
    static func note(_ event: String) {
        #if DIAGNOSTICS && os(iOS)
        let device = UIDevice.current
        device.isBatteryMonitoringEnabled = true
        let heat = ["normal", "fair", "serious", "critical"][ProcessInfo.processInfo.thermalState.rawValue]
        let line = "\(Date.now.ISO8601Format()) battery \(Int(device.batteryLevel * 100))% heat \(heat): \(event)\n"
        let file = URL.documentsDirectory.appending(path: "diagnostics.txt")
        if let handle = try? FileHandle(forWritingTo: file) {
            defer { try? handle.close() }
            _ = try? handle.seekToEnd()
            try? handle.write(contentsOf: Data(line.utf8))
        } else {
            try? Data(line.utf8).write(to: file)
        }
        #endif
    }
}
