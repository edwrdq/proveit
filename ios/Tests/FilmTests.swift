import AVFoundation
import ProveitCore
import Testing
import UIKit
@testable import proveit

struct FilmTests {
    let files = Files(root: URL.temporaryDirectory.appending(path: newID()))

    func film(_ count: Int, _ id: String) throws {
        try files.prepare(id)
        for i in 0..<count {
            let image = Film.draw(CGSize(width: 720, height: 1280)) { c in
                c.setFillColor(red: CGFloat(i) / CGFloat(count), green: 0.5, blue: 0.2, alpha: 1)
                c.fill(CGRect(x: 0, y: 0, width: 720, height: 1280))
            }
            // Slot numbers with a gap, as after a visit to another app.
            try Film.jpeg(image, to: files.frame(id, slot: i < 30 ? i : i + 500))
        }
    }

    @Test func makesACheckedVideoAndOnlyThenDeletesTheFrames() async throws {
        try film(60, "a")
        #expect(files.lastSlot("a") == 559)
        #expect(await Film.make("a", files) == .ready)
        let asset = AVURLAsset(url: files.video("a"))
        #expect(abs(try await asset.load(.duration).seconds - 2) < 0.01)
        let track = try #require(try await asset.loadTracks(withMediaType: .video).first)
        #expect(try await track.load(.naturalSize) == CGSize(width: 540, height: 960))
        let format = try #require(try await track.load(.formatDescriptions).first)
        #expect(CMFormatDescriptionGetMediaSubType(format) == kCMVideoCodecType_H264)
        #expect(!files.exists(files.frames("a")))
        #expect(files.exists(files.still("a")))
    }

    @Test func aStripIsFilledFromEdgeToEdge() async throws {
        try film(60, "s")
        #expect(await Film.make("s", files) == .ready)
        // Two sessions with footage and one without, at a width that divides badly.
        let strip = try #require(Strip.draw([(files.still("s"), 3000), (files.still("s"), 1700), (files.still("none"), 900)], CGSize(width: 797, height: 210)))
        func isInk(_ x: Int, _ y: Int) -> Bool {
            var p = [UInt8](repeating: 0, count: 4)
            CGContext(data: &p, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(),
                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!.draw(strip.cropping(to: CGRect(x: x, y: y, width: 1, height: 1))!, in: CGRect(x: 0, y: 0, width: 1, height: 1))
            return p[1] < 60 // the footage is half green
        }
        #expect((0..<668).allSatisfy { !isInk($0, 0) && !isInk($0, 209) })
        #expect((672..<797).allSatisfy { isInk($0, 100) })
    }

    @Test func aBrokenFrameIsSkipped() async throws {
        try film(3, "b")
        try Data("nonsense".utf8).write(to: files.frame("b", slot: 1))
        #expect(await Film.make("b", files) == .ready)
        #expect(await Film.check(files.video("b"), frames: 2))
    }

    @Test func noFramesMeansNoVideo() async throws {
        try files.prepare("c")
        #expect(await Film.make("c", files) == .nothingFilmed)
    }

    @Test func theSharedCopyIsTheSameVideo() async throws {
        try film(45, "e")
        #expect(await Film.make("e", files) == .ready)
        let copy = files.folder("e").appending(path: "share.mp4")
        try await Shrink.video(files.video("e"), to: copy)
        #expect(try Data(contentsOf: copy) == Data(contentsOf: files.video("e")))
    }

    /// Videos made before they were 540 wide.
    @Test func anOldLargeVideoIsSharedSmallerAndComplete() async throws {
        try files.prepare("e")
        let large = files.video("e"), writer = try AVAssetWriter(outputURL: large, fileType: .mp4)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 720, AVVideoHeightKey: 1280])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: 720, kCVPixelBufferHeightKey as String: 1280])
        writer.add(input)
        #expect(writer.startWriting())
        writer.startSession(atSourceTime: .zero)
        for i in 0..<45 {
            while !input.isReadyForMoreMediaData { try await Task.sleep(for: .milliseconds(5)) }
            var buffer: CVPixelBuffer?
            CVPixelBufferPoolCreatePixelBuffer(nil, try #require(adaptor.pixelBufferPool), &buffer)
            #expect(adaptor.append(try #require(buffer), withPresentationTime: CMTime(value: CMTimeValue(i), timescale: 30)))
        }
        input.markAsFinished()
        await writer.finishWriting()
        let small = files.folder("e").appending(path: "share.mp4")
        try await Shrink.video(large, to: small)
        let track = try #require(try await AVURLAsset(url: small).loadTracks(withMediaType: .video).first)
        #expect(try await track.load(.naturalSize) == CGSize(width: 540, height: 960))
        #expect(await Film.check(small, frames: 45))
    }

    @Test func aFailedVideoKeepsTheFrames() async throws {
        try film(2, "d")
        // A folder where the video should go makes writing fail.
        try FileManager.default.createDirectory(at: files.folder("d").appending(path: "still.jpg/x"), withIntermediateDirectories: true)
        #expect(await Film.make("d", files) == .failed)
        #expect(files.frameList("d").count == 2)
    }
}

@MainActor
struct ActivityTests {
    @Test func liveActivityShowsTheRightClock() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let watch = Session(tagID: nil, plan: .stopwatch, now: start, calendar: .current)
        let up = Activities.state(watch, tag: "chem", now: start + 90)
        #expect(up.anchor == start && !up.countsDown && up.frozen == nil)
        let timer = Session(tagID: nil, plan: .timer(50), now: start, calendar: .current)
        #expect(Activities.state(timer, tag: nil, now: start + 90).anchor == start + 3000)
    }
}
