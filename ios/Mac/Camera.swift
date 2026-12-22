import AVFoundation
import CoreImage
import ProveitCore
@preconcurrency import ScreenCaptureKit
import SwiftUI

/// The webcam or the screen, for the shared code the same as the iPhone's camera.
///
/// Which screen or window is filmed is picked in macOS's own picker. Because of
/// that the app never needs, or asks for, the permission to see the whole screen.
@MainActor
@Observable
final class Camera: NSObject {
    typealias Source = AppModel.Source

    /// What it sees now, for the start screen. nil while there is nothing.
    private(set) var picture: CGImage?
    private(set) var source = Source.desk
    /// The webcam is not allowed, which only System Settings can change.
    private(set) var isRefused = false
    /// Nobody has said yes yet: to the webcam, or to a screen or window.
    var isAsking: Bool { source == .desk ? !isAllowed && !isRefused : filter == nil }

    private var isAllowed = false
    private var filter: SCContentFilter?
    @ObservationIgnored private var isOn = false
    @ObservationIgnored private var shows = false
    @ObservationIgnored private var stream: SCStream?
    @ObservationIgnored private var picking: CheckedContinuation<Bool, Never>?
    /// Called when somebody stopped the filming of the screen from the menu bar.
    @ObservationIgnored var stopped: () -> Void = {}

    @ObservationIgnored private let eye = Eye()
    @ObservationIgnored private let webcam: Webcam

    override init() {
        webcam = Webcam(eye)
        super.init()
        eye.show = { [weak self] image in Task { @MainActor in self?.saw(image) } }
        eye.ended = { [weak self] byPerson in Task { @MainActor in self?.screenEnded(byPerson) } }
        checkPermission()
        #if DEBUG
        if Demo.running { isAllowed = true }
        #endif
    }

    func checkPermission() {
        #if DEBUG
        if Eye.pretends { isAllowed = true; return }
        #endif
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        isAllowed = status == .authorized
        isRefused = status == .denied || status == .restricted
    }

    // MARK: asking

    /// Asks for what is still missing. false if the answer was no.
    func ready() async -> Bool {
        guard isAsking else { return !isRefused || source == .screen }
        if source == .screen { return await pick() }
        _ = await AVCaptureDevice.requestAccess(for: .video)
        checkPermission()
        if isOn { open() }
        return isAllowed
    }

    /// Opens macOS's picker of screens and windows.
    func pick() async -> Bool {
        #if DEBUG
        // A tour on GitHub cannot click in macOS's picker.
        if Eye.pretends { return await pickFirstScreen() }
        #endif
        let picker = SCContentSharingPicker.shared
        var settings = SCContentSharingPickerConfiguration()
        settings.allowedPickerModes = [.singleDisplay, .singleWindow]
        picker.defaultConfiguration = settings
        picker.add(self)
        picker.isActive = true
        picking?.resume(returning: false)
        // Waits until one of the picker's calls below resumes it.
        return await withCheckedContinuation { done in
            picking = done
            picker.present()
        }
    }

    private func picked(_ new: SCContentFilter?) {
        if let new {
            filter = new
            if isOn, source == .screen { close(); open() }
        }
        picking?.resume(returning: new != nil)
        picking = nil
        if filter == nil { SCContentSharingPicker.shared.isActive = false }
    }

    #if DEBUG
    private func pickFirstScreen() async -> Bool {
        guard let screen = try? await SCShareableContent.current.displays.first else { return false }
        picked(SCContentFilter(display: screen, excludingWindows: []))
        return true
    }
    #endif

    // MARK: on and off

    /// Shows what would be filmed, films, or does neither.
    func look(at new: Source, preview: Bool, films: Bool) {
        shows = preview
        eye.shows = preview
        if !preview { picture = nil }
        if new != source { close(); source = new; picture = nil }
        if preview || films { start() } else { stop() }
    }

    func start() {
        guard !isOn else { return }
        isOn = true
        open()
    }

    func stop() {
        guard isOn else { return }
        isOn = false
        close()
        picture = nil
    }

    /// `done` is called with false if there is no fresh picture.
    func save(to file: URL, done: @escaping @Sendable (Bool) -> Void) { eye.save(to: file, done: done) }

    private func saw(_ image: CGImage) { if isOn, shows { picture = image } }

    private func open() {
        #if DEBUG
        if Demo.running { picture = Film.thumbnail(Demo.requested!.images.appending(path: "d_cam.png"), longest: 1440); return }
        if source == .desk, Eye.pretends { return eye.pretend() }
        #endif
        if source == .desk { if isAllowed { webcam.start() } } else { openScreen() }
    }

    private func close() {
        webcam.stop()
        eye.forget()
        guard let old = stream else { return }
        stream = nil
        Task { try? await old.stopCapture() }
    }

    private func openScreen() {
        guard let filter, stream == nil else { return }
        let settings = SCStreamConfiguration()
        let scale = CGFloat(filter.pointPixelScale), full = filter.contentRect.size
        let shrink = min(1, 1920 / max(full.width * scale, full.height * scale, 1))
        settings.width = max(2, Int(full.width * scale * shrink / 2) * 2)
        settings.height = max(2, Int(full.height * scale * shrink / 2) * 2)
        settings.minimumFrameInterval = CMTime(value: 1, timescale: 5)
        settings.pixelFormat = kCVPixelFormatType_32BGRA
        settings.queueDepth = 4 // one of them is kept as the newest picture
        settings.showsCursor = true
        let new = SCStream(filter: filter, configuration: settings, delegate: eye)
        stream = new
        eye.isQuiet = true
        Task {
            do {
                try new.addStreamOutput(eye, type: .screen, sampleHandlerQueue: eye.queue)
                try await new.startCapture()
            } catch {
                if stream === new { screenEnded((error as? SCStreamError)?.code == .userDeclined) }
            }
        }
    }

    private func screenEnded(_ byPerson: Bool) {
        guard stream != nil else { return }
        stream = nil
        eye.forget()
        picture = nil
        if byPerson {
            filter = nil
            SCContentSharingPicker.shared.isActive = false
            stopped()
        } else {
            // The screen was unplugged or asleep. Look again in a moment.
            Task {
                try? await Task.sleep(for: .seconds(2))
                if isOn, source == .screen { openScreen() }
            }
        }
    }
}

// The picker calls these from a thread of its own.
extension Camera: SCContentSharingPickerObserver {
    nonisolated func contentSharingPicker(_: SCContentSharingPicker, didUpdateWith filter: SCContentFilter, for _: SCStream?) {
        nonisolated(unsafe) let filter = filter // only handed over, never used from both sides
        Task { @MainActor in picked(filter) }
    }

    nonisolated func contentSharingPicker(_: SCContentSharingPicker, didCancelFor _: SCStream?) {
        Task { @MainActor in picked(nil) }
    }

    nonisolated func contentSharingPickerStartDidFailWithError(_: any Error) {
        Task { @MainActor in picked(nil) }
    }
}

/// Keeps the newest picture of whatever is filmed, and writes it down when asked.
/// All of its state belongs to one queue, much like a goroutine that owns its data.
/// @unchecked Sendable promises the compiler that we stick to that.
final class Eye: NSObject, @unchecked Sendable {
    let queue = DispatchQueue(label: "camera")
    // Set once, before anything is filmed.
    var show: @Sendable (CGImage) -> Void = { _ in }
    var ended: @Sendable (Bool) -> Void = { _ in }

    private let images = CIContext(options: [.cacheIntermediates: false])
    private var newest: CIImage?
    private var at = ContinuousClock.now
    private var shownAt: ContinuousClock.Instant?
    private var _shows = false, _isQuiet = false

    var shows: Bool {
        get { queue.sync { _shows } }
        set { queue.async { self._shows = newValue } }
    }

    /// A screen sends nothing while nothing moves on it, so its last picture stays good.
    var isQuiet: Bool {
        get { queue.sync { _isQuiet } }
        set { queue.async { self._isQuiet = newValue } }
    }

    func forget() {
        queue.async { [self] in
            newest = nil
            shownAt = nil
            _isQuiet = false
        }
    }

    /// Only on the queue.
    fileprivate func take(_ image: CIImage) {
        newest = image
        at = .now
        // Ten pictures a second are enough to check the framing.
        guard _shows, shownAt.map({ at - $0 > .milliseconds(95) }) ?? true else { return }
        shownAt = at
        // The pool frees temporary objects now instead of at some later point.
        autoreleasepool { if let made = images.createCGImage(image, from: image.extent) { show(made) } }
    }

    func save(to file: URL, done: @escaping @Sendable (Bool) -> Void) {
        queue.async { [self] in
            // An old one means that the webcam has stopped sending.
            guard let newest, _isQuiet || .now - at < .seconds(2) else { return done(false) }
            autoreleasepool {
                let jpeg = images.jpegRepresentation(
                    of: newest, colorSpace: CGColorSpace(name: CGColorSpace.sRGB)!,
                    options: [CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String): 0.8])
                // atomic: written next to it and renamed, so no half picture is left.
                done(jpeg.map { (try? $0.write(to: file, options: .atomic)) != nil } ?? false)
            }
        }
    }

    #if DEBUG
    /// For the tour on GitHub, whose Macs have no webcam: PROVEIT_PICTURE is a file to film instead.
    static let pretends = ProcessInfo.processInfo.environment["PROVEIT_PICTURE"] != nil

    func pretend() {
        queue.async { [self] in
            guard let path = ProcessInfo.processInfo.environment["PROVEIT_PICTURE"], let image = CIImage(contentsOf: URL(filePath: path)) else { return }
            _isQuiet = true
            take(image)
        }
    }
    #endif
}

extension Eye: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(_: AVCaptureOutput, didOutput sample: CMSampleBuffer, from _: AVCaptureConnection) {
        if let pixels = CMSampleBufferGetImageBuffer(sample) { take(CIImage(cvPixelBuffer: pixels)) }
    }
}

extension Eye: SCStreamOutput, SCStreamDelegate {
    func stream(_: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        // Most of what arrives only says that nothing has changed, without a picture.
        let notes = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: false) as? [[SCStreamFrameInfo: Any]]
        guard type == .screen, let status = notes?.first?[.status] as? Int, status == SCFrameStatus.complete.rawValue,
              let pixels = CMSampleBufferGetImageBuffer(sample) else { return }
        take(CIImage(cvPixelBuffer: pixels))
    }

    func stream(_: SCStream, didStopWithError error: any Error) {
        ended((error as? SCStreamError)?.code == .userStopped)
    }
}

/// The webcam that is picked in macOS, or the only one there is.
private final class Webcam: @unchecked Sendable {
    private let session = AVCaptureSession()
    private let output = AVCaptureVideoDataOutput()
    private let eye: Eye
    private var wanted = false
    private var device: AVCaptureDevice?

    init(_ eye: Eye) {
        self.eye = eye
        output.alwaysDiscardsLateVideoFrames = true
        output.setSampleBufferDelegate(eye, queue: eye.queue)
        // One is plugged in or pulled out: look again at which to use.
        for name in [AVCaptureDevice.wasConnectedNotification, AVCaptureDevice.wasDisconnectedNotification, AVCaptureSession.runtimeErrorNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                self?.eye.queue.asyncAfter(deadline: .now() + 1) { self?.again() }
            }
        }
    }

    func start() {
        eye.queue.async { [self] in
            wanted = true
            again()
        }
    }

    func stop() {
        eye.queue.async { [self] in
            guard wanted else { return }
            wanted = false
            if session.isRunning { session.stopRunning() } // turns its light off
        }
    }

    private func again() {
        guard wanted else { return }
        let best = AVCaptureDevice.default(for: .video)
        if best != device || session.inputs.isEmpty { use(best) }
        if device != nil, !session.isRunning { session.startRunning() }
    }

    private func use(_ new: AVCaptureDevice?) {
        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.inputs.forEach(session.removeInput)
        device = nil
        guard let new, let input = try? AVCaptureDeviceInput(device: new), session.canAddInput(input) else { return }
        session.addInput(input)
        if session.outputs.isEmpty, session.canAddOutput(output) { session.addOutput(output) }
        session.sessionPreset = session.canSetSessionPreset(.hd1280x720) ? .hd1280x720 : .high
        device = new
        // Fewer pictures per second means less heat. Not every webcam can go that low,
        // and asking one for a speed it does not have stops the app.
        let slow = 10.0
        if new.activeFormat.videoSupportedFrameRateRanges.contains(where: { $0.minFrameRate <= slow && slow <= $0.maxFrameRate }),
           (try? new.lockForConfiguration()) != nil {
            new.activeVideoMinFrameDuration = CMTime(value: 1, timescale: CMTimeScale(slow))
            new.activeVideoMaxFrameDuration = CMTime(value: 1, timescale: CMTimeScale(slow))
            new.unlockForConfiguration()
        }
    }
}
