import SwiftUI

/// Every colour in the app.
///
/// An enum with no cases cannot be instantiated. Swift code uses one as a
/// namespace, where Go would use a package.
enum Palette {
    /// The two colours themselves. Use them where dark mode changes nothing: on
    /// black, on footage, and in pictures that leave the phone.
    static let chalk = Color(hex: 0xF3EDE0)
    static let night = Color(hex: 0x17130F)
    /// In dark mode, paper and ink change places. The system asks again when it is switched.
    static let paper = Color(light: chalk, dark: night)
    static let ink = Color(light: night, dark: chalk)
    static let red = Color(hex: 0xD6361F)
}

// An extension adds methods to a type that somebody else defined.
private extension Color {
    init(light: Color, dark: Color) {
        #if os(iOS)
        self.init(uiColor: UIColor { UIColor($0.userInterfaceStyle == .dark ? dark : light) })
        #else
        self.init(nsColor: NSColor(name: nil) { NSColor($0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dark : light) })
        #endif
    }

    init(hex: UInt32) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255
        )
    }
}
