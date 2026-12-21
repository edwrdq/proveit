import ProveitCore
import SwiftUI

/// A strip of footage: narrow slices that move through the session from left to
/// right. Sessions of one day are joined in order, each as wide as it was long.
/// A session with no footage here is plain ink.
struct Strip: View {
    let sessions: [Session]
    let files: Files
    let size: CGSize
    @Environment(\.displayScale) private var scale
    @State private var image: CGImage?

    var body: some View {
        ZStack {
            Palette.ink
            if let image { Image(decorative: image, scale: scale) }
        }
        .frame(width: size.width, height: size.height)
        .clipped()
        .task(id: key) {
            let parts = sessions.map { (files.sheet($0.id), $0.length) }
            let pixels = CGSize(width: (size.width * scale).rounded(), height: (size.height * scale).rounded())
            image = await Task.detached { Strip.draw(parts, pixels) }.value
        }
    }

    private var key: String { sessions.map(\.id).joined() + "\(size)" }

    /// Nonisolated, so it may run away from the main thread.
    nonisolated static func draw(_ parts: [(sheet: URL, length: TimeInterval)], _ size: CGSize) -> CGImage? {
        let total = parts.reduce(0) { $0 + max($1.length, 1) }
        guard size.width >= 1, size.height >= 1 else { return nil }
        return Film.draw(size) { context in
            context.setFillColor(red: 0x17 / 255, green: 0x13 / 255, blue: 0x0F / 255, alpha: 1)
            context.fill(CGRect(origin: .zero, size: size))
            // One scene is as wide as the strip is high, then it starts again.
            let scene = CGSize(width: size.height, height: size.height)
            let slice = scene.width / 6
            var left: CGFloat = 0
            for part in parts {
                let width = size.width * max(part.length, 1) / total
                defer { left += width }
                guard let sheet = Film.thumbnail(part.sheet, longest: Int(Film.sheetCell.width) * Film.sheetCount) else { continue }
                let count = max(1, Int((width / slice).rounded()))
                let step = width / CGFloat(count)
                let cell = CGFloat(sheet.width) / CGFloat(Film.sheetCount)
                for i in 0..<count {
                    let n = min(Film.sheetCount - 1, (2 * i + 1) * Film.sheetCount / (2 * count))
                    guard let picture = sheet.cropping(to: CGRect(x: cell * CGFloat(n), y: 0, width: cell, height: CGFloat(sheet.height)))
                    else { continue }
                    let x = CGFloat(i) * step
                    let sceneLeft = min((x / scene.width).rounded(.down) * scene.width, max(0, width - scene.width))
                    context.saveGState()
                    context.clip(to: CGRect(x: left + x, y: 0, width: step + 1, height: size.height))
                    context.draw(picture, in: Film.filling(CGSize(width: max(scene.width, width < scene.width ? width : 0), height: scene.height), with: picture)
                        .offsetBy(dx: left + max(0, sceneLeft), dy: 0))
                    context.restoreGState()
                }
            }
        }
    }
}
