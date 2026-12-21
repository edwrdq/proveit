import SwiftUI

/// Every colour in the app.
///
/// An enum with no cases cannot be instantiated. Swift code uses one as a
/// namespace, where Go would use a package.
enum Palette {
    static let paper = Color(hex: 0xF3EDE0)
    static let ink = Color(hex: 0x17130F)
    static let red = Color(hex: 0xD6361F)
}

// An extension adds methods to a type that somebody else defined.
private extension Color {
    init(hex: UInt32) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255
        )
    }
}
