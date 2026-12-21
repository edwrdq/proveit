import Foundation

public struct Tag: Codable, Hashable, Identifiable, Sendable {
    public let id: String
    public var name: String
    public let createdAt: Date

    public init(id: String = newID(), name: String, now: Date) {
        self.id = id
        self.name = name
        createdAt = now
    }

    static let longestName = 40

    /// Trims, joins lines and limits the length. nil if nothing is left.
    public static func clean(_ name: String) -> String? {
        let words = name.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return words.isEmpty ? nil : String(words.prefix(longestName))
    }
}
