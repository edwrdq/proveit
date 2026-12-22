import ProveitCore
import SwiftUI

/// A strip of footage: a band of the session's still, whose slices move through the
/// session from left to right. Sessions of one day are joined in order, each as wide as it was long.
/// A session with no footage here is plain ink.
struct Strip: View {
    let sessions: [Session]
    let files: Files
    let size: CGSize
    @Environment(\.displayScale) private var scale
    @State private var image: CGImage?

    var body: some View {
        Group {
            // Resizable, so that no hair of ink shows where sizes were rounded.
            if let image { Image(decorative: image, scale: scale).resizable() } else { Palette.ink }
        }
        .frame(width: size.width, height: size.height)
        .clipped()
        .task(id: key) {
            let parts = sessions.map { (files.still($0.id), $0.length) }
            let pixels = CGSize(width: (size.width * scale).rounded(), height: (size.height * scale).rounded())
            image = await Task.detached { Strip.draw(parts, pixels) }.value
        }
    }

    private var key: String { sessions.map(\.id).joined() + "\(size)" }

    /// Nonisolated, so it may run away from the main thread.
    nonisolated static func draw(_ parts: [(still: URL, length: TimeInterval)], _ size: CGSize) -> CGImage? {
        let total = parts.reduce(0) { $0 + max($1.length, 1) }
        guard size.width >= 1, size.height >= 1 else { return nil }
        return Film.draw(size) { context in
            context.setFillColor(red: 0x17 / 255, green: 0x13 / 255, blue: 0x0F / 255, alpha: 1)
            context.fill(CGRect(origin: .zero, size: size))
            var left: CGFloat = 0
            for part in parts {
                let place = CGRect(x: left, y: 0, width: size.width * max(part.length, 1) / total, height: size.height)
                left += place.width
                // Stills are 3 wide and 4 high.
                guard let still = Film.thumbnail(part.still, longest: Int(max(place.width * 4 / 3, place.height).rounded(.up))) else { continue }
                var picture = Film.filling(place.size, with: still).offsetBy(dx: left - place.width, dy: 0)
                // A wide strip shows only a band of the picture. Faces are above the
                // middle. y points up here, so this puts a third of the rest on top.
                picture.origin.y = -(picture.height - place.height) * 2 / 3
                context.saveGState()
                context.clip(to: place)
                context.draw(still, in: picture)
                context.restoreGState()
            }
        }
    }
}
