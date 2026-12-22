import AVFoundation
import CoreImage

/// The front camera. It runs at a low frame rate and saves a JPEG when asked.
///
/// All capture work happens on one serial queue, much like a goroutine that owns
/// its state. @unchecked Sendable promises the compiler that we stick to that.
final class Camera: NSObject, @unchecked Sendable {
    let session = AVCaptureSession()

    private let queue = DispatchQueue(label: "camera")
    private let output = AVCaptureVideoDataOutput()
    private let images = CIContext(options: [.cacheIntermediates: false])
    private var configured = false
    private var wanted: Request?

    private struct Request {
        let file: URL
        let done: @Sendable (Bool) -> Void
    }

    override init() {
        super.init()
        // iOS interrupts the camera when the app leaves the screen and resumes it
        // by itself on return. Only a crash of the media service needs our help.
        NotificationCenter.default.addObserver(
            forName: AVCaptureSession.runtimeErrorNotification, object: session, queue: nil
        ) { [weak self] note in
            // weak: do not keep the camera alive just for this callback.
            let error = note.userInfo?[AVCaptureSessionErrorKey] as? AVError
            if error?.code == .mediaServicesWereReset { self?.start() }
        }
    }

    /// Asks the user the first time only.
    static func allowed() async -> Bool {
        // The question would cover every picture that CI takes.
        if await Demo.running { return true }
        return await AVCaptureDevice.requestAccess(for: .video)
    }

    /// Ready to film, as far as asking goes.
    func ready() async -> Bool { await Self.allowed() }

    static var isRefused: Bool {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        return status == .denied || status == .restricted
    }

    func start() {
        queue.async { [self] in
            if !configured { configured = configure() }
            if configured, !session.isRunning { session.startRunning() }
        }
    }

    func stop() {
        queue.async { [self] in
            fail()
            if session.isRunning { session.stopRunning() }
        }
    }

    /// Saves the next picture the camera delivers. `done` is called on the camera
    /// queue, with false if the picture could not be saved. While the camera is
    /// interrupted nothing arrives, and a newer request replaces this one.
    func save(to file: URL, done: @escaping @Sendable (Bool) -> Void) {
        queue.async { [self] in
            fail()
            wanted = Request(file: file, done: done)
        }
    }

    private func fail() {
        wanted?.done(false)
        wanted = nil
    }

    private func configure() -> Bool {
        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front),
              let input = try? AVCaptureDeviceInput(device: device)
        else { return false } // the simulator has no camera

        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.sessionPreset = .hd1280x720
        guard session.canAddInput(input), session.canAddOutput(output) else { return false }
        session.addInput(input)
        session.addOutput(output)
        output.alwaysDiscardsLateVideoFrames = true
        output.setSampleBufferDelegate(self, queue: queue)

        // The sensor is mounted sideways. 90 degrees makes portrait pictures.
        if let connection = output.connection(with: .video), connection.isVideoRotationAngleSupported(90) {
            connection.videoRotationAngle = 90
        }
        slowDown(device)
        return true
    }

    /// Fewer pictures per second means less heat and battery. 10 still looks fine
    /// when checking the framing.
    private func slowDown(_ device: AVCaptureDevice) {
        let ranges = device.activeFormat.videoSupportedFrameRateRanges
        guard let slowest = ranges.map(\.minFrameRate).min(), (try? device.lockForConfiguration()) != nil else { return }
        let rate = CMTime(value: 1, timescale: CMTimeScale(max(10, slowest.rounded(.up))))
        device.activeVideoMinFrameDuration = rate
        device.activeVideoMaxFrameDuration = rate
        device.unlockForConfiguration()
    }
}

extension Camera: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(_: AVCaptureOutput, didOutput sample: CMSampleBuffer, from _: AVCaptureConnection) {
        guard let request = wanted, let pixels = CMSampleBufferGetImageBuffer(sample) else { return }
        wanted = nil
        // The pool frees temporary objects now instead of at some later point.
        autoreleasepool {
            let jpeg = images.jpegRepresentation(
                of: CIImage(cvPixelBuffer: pixels), colorSpace: CGColorSpace(name: CGColorSpace.sRGB)!,
                options: [CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String): 0.8])
            // atomic: written next to it and renamed, so no half picture is left.
            let saved = jpeg.map { (try? $0.write(to: request.file, options: .atomic)) != nil }
            request.done(saved ?? false)
        }
    }
}
