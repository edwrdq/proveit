import AVFoundation
import ImageIO
import ProveitCore
import SwiftUI

/// Turns a session's frames into its video and its still, and deletes the frames once the video is known to be good.
@MainActor
@Observable
final class Maker {
    enum State: Equatable { case making, ready, nothingFilmed, failed }

    private(set) var states: [String: State] = [:]
    private let files: Files

    /// Called when a new video is there.
    @ObservationIgnored var made: () -> Void = {}

    init(files: Files) { self.files = files }

    func state(_ session: String) -> State {
        states[session] ?? (files.exists(files.video(session)) ? .ready : .nothingFilmed)
    }

    func make(_ session: String) {
        guard states[session] != .making else { return }
        states[session] = .making
        // Ask iOS for a little more time if the user leaves right now. If that is
        // not enough, the next launch starts over: the frames are still there.
        let work = Platform.finishing()
        Task {
            // detached: off the main thread, so the screen keeps moving.
            let state = await Task.detached(priority: .userInitiated) { [files] in
                await Film.make(session, files)
            }.value
            states[session] = state
            if state == .ready { made() }
            Diagnostics.note("video \(session): \(state)")
            work.done()
        }
    }
}

enum Film {
    static func make(_ session: String, _ files: Files) async -> Maker.State {
        let frames = files.frameList(session).filter { CGImageSourceCreateWithURL($0 as CFURL, nil).map { CGImageSourceGetCount($0) > 0 } ?? false }
        let video = files.video(session)
        guard !frames.isEmpty else {
            try? FileManager.default.removeItem(at: files.frames(session))
            return files.exists(video) ? .ready : .nothingFilmed
        }
        do {
            try jpeg(slices(frames, count: 11, size: stillSize), to: files.still(session))
            let draft = files.folder(session).appending(path: "draft.mp4")
            try? FileManager.default.removeItem(at: draft)
            try await write(frames, to: draft)
            guard await check(draft, frames: frames.count) else { throw Failure.badVideo }
            _ = try FileManager.default.replaceItemAt(video, withItemAt: draft)
            try FileManager.default.removeItem(at: files.frames(session))
            return .ready
        } catch {
            return .failed // the frames stay, and the next launch tries again
        }
    }

    enum Failure: Error { case badVideo, cannotWrite }

    /// 540 x 960 at about 1.5 Mbit/s: an hour of work is 24 seconds and some 4.5 MB.
    /// The same video stays on the phone, is shared and is backed up.
    static let longest = 960, bitRate = 1_500_000

    /// The shape of the finished screen, on the phone and on a computer.
    #if os(iOS)
    static let stillSize = CGSize(width: 1080, height: 1440)
    #else
    static let stillSize = CGSize(width: 1600, height: 640)
    #endif

    private static func write(_ frames: [URL], to file: URL) async throws {
        guard let first = thumbnail(frames[0], longest: longest) else { throw Failure.cannotWrite }
        let size = CGSize(width: first.width / 2 * 2, height: first.height / 2 * 2) // H.264 wants even sizes
        let writer = try AVAssetWriter(outputURL: file, fileType: .mp4)
        writer.shouldOptimizeForNetworkUse = true
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: size.width, AVVideoHeightKey: size.height,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: bitRate,
                AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
            ],
        ])
        input.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: size.width, kCVPixelBufferHeightKey as String: size.height,
        ])
        writer.add(input)
        guard writer.startWriting() else { throw writer.error ?? Failure.cannotWrite }
        writer.startSession(atSourceTime: .zero)

        for (i, frame) in frames.enumerated() {
            while !input.isReadyForMoreMediaData {
                guard writer.status == .writing else { throw writer.error ?? Failure.cannotWrite }
                try await Task.sleep(for: .milliseconds(5))
            }
            let time = CMTime(value: CMTimeValue(i), timescale: CMTimeScale(Defaults.framesPerSecond))
            try autoreleasepool {
                guard let pool = adaptor.pixelBufferPool, let image = thumbnail(frame, longest: longest),
                      let buffer = pixels(image, size, pool), adaptor.append(buffer, withPresentationTime: time)
                else { throw writer.error ?? Failure.cannotWrite }
            }
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTime(value: CMTimeValue(frames.count), timescale: CMTimeScale(Defaults.framesPerSecond)))
        await writer.finishWriting()
        guard writer.status == .completed else { throw writer.error ?? Failure.cannotWrite }
    }

    private static func pixels(_ image: CGImage, _ size: CGSize, _ pool: CVPixelBufferPool) -> CVPixelBuffer? {
        var made: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made)
        guard let buffer = made else { return nil }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let context = CGContext(
            data: CVPixelBufferGetBaseAddress(buffer), width: Int(size.width), height: Int(size.height),
            bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
        else { return nil }
        context.draw(image, in: CGRect(origin: .zero, size: size))
        return buffer
    }

    /// Reads the video back from start to end: every frame must decode.
    static func check(_ file: URL, frames: Int) async -> Bool {
        let asset = AVURLAsset(url: file)
        guard let track = try? await asset.loadTracks(withMediaType: .video).first,
              let reader = try? AVAssetReader(asset: asset) else { return false }
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
        ])
        reader.add(output)
        guard reader.startReading() else { return false }
        var count = 0
        while let sample = output.copyNextSampleBuffer() {
            if CMSampleBufferGetImageBuffer(sample) != nil { count += 1 }
        }
        return reader.status == .completed && count == frames
    }

    // MARK: pictures

    /// Vertical slices from across the session, earliest on the left. Together
    /// they still show one scene, because slice n comes from place n in its frame.
    static func slices(_ frames: [URL], count: Int, size: CGSize) -> CGImage? {
        let n = min(count, frames.count)
        return draw(size) { context in
            for i in 0..<n {
                // From the middle of each nth of the session.
                guard let image = thumbnail(frames[(2 * i + 1) * frames.count / (2 * n)], longest: 2000) else { continue }
                context.saveGState()
                context.clip(to: CGRect(x: size.width * CGFloat(i) / CGFloat(n), y: 0,
                                        width: size.width / CGFloat(n) + 1, height: size.height))
                context.draw(image, in: filling(size, with: image))
                context.restoreGState()
            }
        }
    }

    /// Where to draw an image so that it covers `size`, cut evenly at the edges.
    static func filling(_ size: CGSize, with image: CGImage) -> CGRect {
        let scale = max(size.width / CGFloat(image.width), size.height / CGFloat(image.height))
        let w = CGFloat(image.width) * scale, h = CGFloat(image.height) * scale
        return CGRect(x: (size.width - w) / 2, y: (size.height - h) / 2, width: w, height: h)
    }

    static func draw(_ size: CGSize, _ work: (CGContext) -> Void) -> CGImage? {
        guard let context = CGContext(
            data: nil, width: Int(size.width), height: Int(size.height), bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
        else { return nil }
        context.interpolationQuality = .high
        work(context)
        return context.makeImage()
    }

    static func thumbnail(_ file: URL, longest: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(file as CFURL, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: longest,
        ] as CFDictionary)
    }

    static func jpeg(_ image: CGImage?, to file: URL) throws {
        guard let image, let out = CGImageDestinationCreateWithURL(file as CFURL, "public.jpeg" as CFString, 1, nil)
        else { throw Failure.cannotWrite }
        CGImageDestinationAddImage(out, image, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
        guard CGImageDestinationFinalize(out) else { throw Failure.cannotWrite }
    }
}
