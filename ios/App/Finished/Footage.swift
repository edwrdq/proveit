import Photos
import ProveitCore
import SwiftUI

/// The still with a play button and the wordmark. Playing happens in its place.
/// Used by the finished screen and by a day in history.
struct Footage: View {
    let session: Session
    let unit: CGFloat
    @Environment(AppModel.self) private var model
    @State private var playing = false

    var body: some View {
        let state = model.maker.state(session.id)
        ZStack(alignment: .bottomLeading) {
            Palette.night
            if playing {
                Player(url: model.files.video(session.id)) { playing = false }
                    .onTapGesture { playing = false }
                    .accessibilityLabel("stop")
                    .accessibilityAddTraits(.isButton)
            } else {
                if let still = UIImage(contentsOfFile: model.files.still(session.id).path) {
                    // An overlay, so that the picture cannot push the layout around.
                    Color.clear.overlay { Image(uiImage: still).resizable().scaledToFill() }.clipped()
                        .accessibilityHidden(true)
                }
                HStack(alignment: .center) {
                    switch state {
                    case .ready:
                        Button { playing = true } label: {
                            HStack(spacing: 12 * unit) {
                                Triangle().frame(width: 18 * unit, height: 22 * unit)
                                Text(videoLength).font(.words(22 * unit))
                            }
                            .frame(minHeight: 44).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("play, \(videoLength)")
                    case .making:
                        Text("making the video").font(.words(22 * unit)).frame(minHeight: 44)
                    case .failed:
                        Button("try again") { model.maker.make(session.id) }.font(.words(22 * unit)).frame(minHeight: 44)
                    case .nothingFilmed:
                        EmptyView()
                    }
                    Spacer()
                    Wordmark(drawing: .short, height: 56 * unit, color: .white, writes: .always)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .foregroundStyle(.white)
                .padding(.horizontal, 26 * unit)
                .padding(.bottom, 20 * unit)
            }
        }
    }

    private var videoLength: String {
        let seconds = max(1, Int(model.videoSeconds(session.id).rounded()))
        return seconds == 1 ? "1 second" : "\(seconds) seconds"
    }

    private struct Triangle: Shape {
        func path(in r: CGRect) -> Path {
            Path { p in
                p.move(to: r.origin)
                p.addLine(to: CGPoint(x: r.maxX, y: r.midY))
                p.addLine(to: CGPoint(x: r.minX, y: r.maxY))
                p.closeSubpath()
            }
        }
    }
}

/// `save video`. Its own word reports what happened.
struct SaveVideo: View {
    let session: Session
    var size: CGFloat = 22
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @State private var word = "save video"

    var body: some View {
        Button(word) { Task { await save() } }
            .font(.words(size)).frame(minHeight: 56).contentShape(Rectangle()).buttonStyle(.plain)
            .disabled(model.maker.state(session.id) != .ready)
    }

    private func save() async {
        // addOnly: we may add to Photos but cannot look into it.
        switch await PHPhotoLibrary.requestAuthorization(for: .addOnly) {
        case .authorized, .limited:
            let video = model.files.video(session.id)
            do {
                try await PHPhotoLibrary.shared().performChanges {
                    _ = PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: video)
                }
                word = "saved"
            } catch { word = "not saved" }
        default:
            if word == "allow photos" { openURL(URL(string: UIApplication.openSettingsURLString)!) }
            word = "allow photos"
        }
    }
}
