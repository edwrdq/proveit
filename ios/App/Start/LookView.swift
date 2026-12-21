import AVFoundation
import SwiftUI

/// Checks the framing before starting: the live picture, edge to edge, with the
/// same red circle to start from.
struct LookView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @State private var refused = Camera.isRefused
    @State private var starting = false

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            ZStack(alignment: .topLeading) {
                Color.black
                if refused {
                    // The one thing to do about it is in Settings.
                    Button { openURL(URL(string: UIApplication.openSettingsURLString)!) } label: {
                        Text("allow the\ncamera").font(.big(80 * u)).lineSpacing(-18 * u).foregroundStyle(Palette.paper)
                    }
                    .buttonStyle(.plain)
                    .padding(.leading, 26 * u)
                    .padding(.top, f.top + 98 * u)
                } else {
                    Preview(session: model.camera.session).accessibilityLabel("camera")
                }
                HStack {
                    Spacer()
                    LinkWord("back", size: 22) { model.path.removeLast() }.foregroundStyle(.white)
                }
                .padding(.horizontal, 26 * u)
                .padding(.top, f.top)
                StartCircle(unit: u) {
                    guard !starting else { return }
                    starting = true
                    Task { await model.start() }
                }
                // Lower than on the start screen, to cover less of the picture.
                .position(x: f.size.width / 2, y: f.size.height - 170 * u + 230 * u)
            }
            .ignoresSafeArea()
        }
        .task {
            if await Camera.allowed() { model.camera.start() } else { refused = true }
        }
        .onDisappear { if model.stage != .recording { model.camera.stop() } }
    }
}

/// SwiftUI has no camera view, so this wraps the UIKit layer that is one.
struct Preview: UIViewRepresentable {
    let session: AVCaptureSession

    final class LayerView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    func makeUIView(context _: Context) -> LayerView {
        let view = LayerView()
        view.preview.session = session
        view.preview.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_: LayerView, context _: Context) {}
}
