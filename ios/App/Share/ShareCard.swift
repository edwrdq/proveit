import AVFoundation
import CoreImage
import ProveitCore
import SwiftUI

/// The picture people post: footage on top, and below it the clock from the
/// recording screen on paper, with the red dot as its colon.
struct ShareCard {
    enum Shape: String, CaseIterable, Sendable {
        case tall, square
        var size: CGSize { self == .tall ? CGSize(width: 1080, height: 1920) : CGSize(width: 1080, height: 1080) }
        /// From the top, across the full width.
        var footage: CGRect { CGRect(x: 0, y: 0, width: 1080, height: self == .tall ? 1260 : 560) }
        var digits: CGFloat { self == .tall ? 655 : 520 }
        var baseline: CGFloat { self == .tall ? 1770 : 962 }
        var words: CGFloat { self == .tall ? 110 : 88 }
        var wordsBaseline: CGFloat { self == .tall ? 1876 : 1048 }
        var sign: CGFloat { self == .tall ? 100 : 84 }
    }

    let length: TimeInterval
    let tag: String?
    let shape: Shape

    /// The card without footage, or with a still in its place.
    func image(footage: CGImage?) -> CGImage? {
        let size = shape.size, hole = shape.footage
        return Film.draw(size) { c in
            // Core Graphics counts from the bottom. Flip it, so that positions
            // read like the ones on screen.
            c.translateBy(x: 0, y: size.height)
            c.scaleBy(x: 1, y: -1)
            c.fill(Palette.chalk, CGRect(origin: .zero, size: size))
            c.fill(Palette.night, hole)
            if let footage {
                c.saveGState()
                c.clip(to: hole)
                let spot = Film.filling(hole.size, with: footage)
                c.translateBy(x: spot.minX, y: spot.maxY)
                c.scaleBy(x: 1, y: -1)
                c.draw(footage, in: CGRect(origin: .zero, size: spot.size))
                c.restoreGState()
            }
            clock(c)
            words(c)
        }
    }

    private func clock(_ c: CGContext) {
        let left: CGFloat = 56, room = shape.size.width - 2 * left
        let minutes = Int(length) / 60
        // Under a minute the clock would read 0:00, so it shows seconds instead.
        let parts = minutes == 0 ? ["0", String(format: "%02d", Int(length))]
            : ["\(minutes / 60)", String(format: "%02d", minutes % 60)]
        func set(_ s: CGFloat) -> (Glyphs, Glyphs, CGFloat) {
            (Glyphs(parts[0], size: s, tracking: -0.02), Glyphs(parts[1], size: s, tracking: -0.02), 0.27 * s)
        }
        var s = shape.digits
        var (a, b, gap) = set(s)
        let width = a.width + gap + b.width
        if width > room { s *= room / width; (a, b, gap) = set(s) }
        c.fill(Palette.night, a.path.offsetBy(dx: left, dy: shape.baseline))
        c.fill(Palette.night, b.path.offsetBy(dx: left + a.width + gap, dy: shape.baseline))
        let r = 0.115 * s, middle = CGPoint(x: left + a.width + gap / 2 - 0.01 * s, y: shape.baseline - 0.3275 * s)
        c.fill(Palette.red, Path(ellipseIn: CGRect(x: middle.x - r, y: middle.y - r, width: 2 * r, height: 2 * r)))
    }

    private func words(_ c: CGContext) {
        let sign = Drawing.short, scale = shape.sign / sign.viewBox.height
        let signLeft = shape.size.width - 64 - sign.viewBox.width * scale
        let signTop = shape.wordsBaseline + 22 - shape.sign
        c.saveGState()
        c.translateBy(x: signLeft - sign.viewBox.minX * scale, y: signTop - sign.viewBox.minY * scale)
        c.scaleBy(x: scale, y: scale)
        c.setStrokeColor(UIColor(Palette.night).cgColor)
        c.setLineWidth(sign.strokeWidth)
        c.setLineCap(.round)
        c.setLineJoin(.round)
        for stroke in sign.strokes { c.addPath(stroke.cgPath); c.strokePath() }
        c.restoreGState()

        guard let tag else { return }
        var text = "of \(tag)", size = shape.words
        let room = signLeft - 60 - 40
        size = max(size * 0.6, min(size, size * room / Glyphs(text, size: size, tracking: -0.02).width))
        while text.count > 4, Glyphs(text, size: size, tracking: -0.02).width > room {
            text = text.dropLast(text.hasSuffix("…") ? 2 : 1) + "…"
        }
        c.fill(Palette.night, Glyphs(text, size: size, tracking: -0.02).path.offsetBy(dx: 60, dy: shape.wordsBaseline))
    }

    // MARK: files to share

    /// Written with a readable name, because other apps show it.
    func picture(_ still: URL) throws -> URL {
        let file = try Self.temporary("proveit.jpg")
        try Film.jpeg(image(footage: Film.thumbnail(still, longest: 1920)), to: file)
        return file
    }

    /// The same card with the timelapse playing in it.
    func video(_ timelapse: URL) async throws -> URL {
        guard let base = image(footage: nil).map({ CIImage(cgImage: $0) }) else { throw Film.Failure.cannotWrite }
        let file = try Self.temporary("proveit.mp4")
        let size = shape.size, hole = shape.footage
        let asset = AVURLAsset(url: timelapse)
        guard let track = try await asset.loadTracks(withMediaType: .video).first else { throw Film.Failure.badVideo }

        let reader = try AVAssetReader(asset: asset)
        let source = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange])
        reader.add(source)
        let writer = try AVAssetWriter(outputURL: file, fileType: .mp4)
        writer.shouldOptimizeForNetworkUse = true
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: size.width, AVVideoHeightKey: size.height,
            AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 8_000_000]])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: size.width, kCVPixelBufferHeightKey as String: size.height])
        writer.add(input)
        guard reader.startReading(), writer.startWriting() else { throw writer.error ?? Film.Failure.cannotWrite }
        writer.startSession(atSourceTime: .zero)

        let images = CIContext()
        // Core Image counts from the bottom, too.
        let target = CGRect(x: 0, y: size.height - hole.height, width: hole.width, height: hole.height)
        while let sample = source.copyNextSampleBuffer() {
            try Task.checkCancellation()
            guard let pixels = CMSampleBufferGetImageBuffer(sample) else { continue }
            while !input.isReadyForMoreMediaData { try await Task.sleep(for: .milliseconds(5)) }
            let frame = CIImage(cvPixelBuffer: pixels)
            let scale = max(target.width / frame.extent.width, target.height / frame.extent.height)
            let placed = frame.transformed(by: CGAffineTransform(
                translationX: target.midX - frame.extent.width * scale / 2,
                y: target.midY - frame.extent.height * scale / 2).scaledBy(x: scale, y: scale)).cropped(to: target)
            var made: CVPixelBuffer?
            if let pool = adaptor.pixelBufferPool { CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made) }
            guard let buffer = made else { throw Film.Failure.cannotWrite }
            images.render(placed.composited(over: base), to: buffer)
            guard adaptor.append(buffer, withPresentationTime: CMSampleBufferGetPresentationTimeStamp(sample))
            else { throw writer.error ?? Film.Failure.cannotWrite }
        }
        guard reader.status == .completed else { throw reader.error ?? Film.Failure.badVideo }
        input.markAsFinished()
        writer.endSession(atSourceTime: try await asset.load(.duration))
        await writer.finishWriting()
        guard writer.status == .completed else { throw writer.error ?? Film.Failure.cannotWrite }
        return file
    }

    private static func temporary(_ name: String) throws -> URL {
        let folder = URL.temporaryDirectory.appending(path: "share-\(newID())")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appending(path: name)
    }
}

private extension CGContext {
    func fill(_ color: Color, _ rect: CGRect) { fill(color, Path(rect)) }
    func fill(_ color: Color, _ path: Path) {
        setFillColor(UIColor(color).cgColor)
        addPath(path.cgPath)
        fillPath()
    }
}
