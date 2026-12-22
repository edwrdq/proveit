import AVFoundation
import ProveitCore
import SwiftUI

/// One design pixel. The designs are 1200 x 760 and grow with the window.
private struct UnitKey: EnvironmentKey { static let defaultValue: CGFloat = 1 }
extension EnvironmentValues {
    var unit: CGFloat {
        get { self[UnitKey.self] }
        set { self[UnitKey.self] = newValue }
    }
}

/// A whole window, measured in design pixels from its top left corner.
struct Sheet<Content: View>: View {
    var width: CGFloat = 1200, height: CGFloat = 760
    var color = Palette.ink, back = Palette.paper
    @ViewBuilder let content: (CGFloat, CGSize) -> Content // unit, size of the window

    var body: some View {
        GeometryReader { proxy in
            let u = min(proxy.size.width / width, proxy.size.height / height)
            ZStack(alignment: .topLeading) { content(u, proxy.size) }
                .frame(width: proxy.size.width, height: proxy.size.height, alignment: .topLeading)
                .clipped()
                .environment(\.unit, u)
        }
        .foregroundStyle(color)
        .background(back)
        .ignoresSafeArea()
    }
}

/// The big condensed type. The line may be lower than the letters, which then hang
/// out evenly above and below, as in the design.
struct Big: View {
    let text: String
    let size: CGFloat, line: CGFloat, spacing: CGFloat
    @Environment(\.unit) private var u

    init(_ text: String, _ size: CGFloat, _ line: CGFloat, spacing: CGFloat = -0.01) {
        self.text = text
        self.size = size
        self.line = line
        self.spacing = spacing
    }

    /// Smaller if it would be wider than this, in design pixels.
    init(_ text: String, _ size: CGFloat, _ line: CGFloat, fits width: CGFloat) {
        let natural = Glyphs(text, size: size, tracking: -0.015).width
        self.init(text, size * min(1, width / max(natural, 1)), line, spacing: -0.015)
    }

    var body: some View {
        Text(text).font(.big(size * u)).tracking(spacing * size * u).lineLimit(1).fixedSize().frame(height: line * u)
    }
}

/// Everything that is not big. Its line is 44 high.
struct Word: View {
    let text: String
    let size: CGFloat
    var underline = false
    @Environment(\.unit) private var u

    init(_ text: String, _ size: CGFloat, underline: Bool = false) {
        self.text = text
        self.size = size
        self.underline = underline
    }

    var body: some View {
        Text(text).font(.words(size * u)).lineLimit(1).fixedSize()
            .overlay(alignment: .bottom) { if underline { Rectangle().frame(height: 2 * u).offset(y: 2 * u) } }
            .frame(height: 44 * u).contentShape(Rectangle())
    }
}

/// A word that is picked by clicking it, and then has a pen circle.
struct Pick: View {
    let word: String, size: CGFloat, on: Bool, shape: Int
    let action: () -> Void
    @Environment(\.unit) private var u

    init(_ word: String, _ size: CGFloat = 28, on: Bool, shape: Int, action: @escaping () -> Void) {
        self.word = word
        self.size = size
        self.on = on
        self.shape = shape
        self.action = action
    }

    var body: some View {
        Button(action: action) { Word(word, size) }
            .background { PenCircle(size: .small, shape: shape, shown: on, scale: u) }
            .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The still, or the video playing in its place. A video is shown whole.
struct Footage: View {
    let still: Picture?
    let video: URL?
    @Binding var playing: Bool

    var body: some View {
        // An overlay, so that the picture cannot push the layout around.
        (still == nil ? Palette.ink : playing ? .black : Palette.night)
            .overlay {
                if playing, let video {
                    Player(url: video) { playing = false }.onTapGesture { playing = false }
                } else if let still {
                    Image(picture: still).resizable().scaledToFill()
                }
            }
            .clipped()
            .accessibilityHidden(true)
    }
}

/// `▶ 17 seconds`
struct PlayWord: View {
    let seconds: Double
    let action: () -> Void
    @Environment(\.unit) private var u

    var body: some View {
        let whole = max(1, Int(seconds.rounded())), text = whole == 1 ? "1 second" : "\(whole) seconds"
        Button(action: action) {
            HStack(spacing: 12 * u) {
                Path { p in p.addLines([.zero, CGPoint(x: 18 * u, y: 11 * u), CGPoint(x: 0, y: 22 * u)]) }.frame(width: 18 * u, height: 22 * u)
                Word(text, 24)
            }
            .contentShape(Rectangle())
        }
        .accessibilityLabel("play, \(text)")
    }
}

/// Plays a video once, without controls. `ended` is called at the end.
/// SwiftUI's own player has controls, so this wraps the layer below it.
struct Player: NSViewRepresentable {
    let url: URL
    let ended: () -> Void

    final class LayerView: NSView {
        let video = AVPlayerLayer()
        var observer: NSObjectProtocol?

        init(_ player: AVPlayer) {
            super.init(frame: .zero)
            video.player = player
            layer = video
            wantsLayer = true
        }

        @available(*, unavailable) required init?(coder _: NSCoder) { fatalError() }
        // Clicks belong to SwiftUI.
        override func hitTest(_: NSPoint) -> NSView? { nil }
    }

    func makeNSView(context _: Context) -> LayerView {
        let player = AVPlayer(url: url), view = LayerView(player)
        view.observer = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: player.currentItem, queue: .main
        ) { _ in MainActor.assumeIsolated { ended() } }
        player.play()
        return view
    }

    func updateNSView(_: LayerView, context _: Context) {}

    static func dismantleNSView(_ view: LayerView, coordinator _: ()) {
        view.video.player?.pause()
        if let observer = view.observer { NotificationCenter.default.removeObserver(observer) }
    }
}

/// `save video`: a copy in the Movies folder. Its own word reports what happened.
struct SaveVideo: View {
    let session: Session
    @Environment(AppModel.self) private var model
    @State private var word = "save video"

    var body: some View {
        Button { word = (try? model.saveToMovies(session)) != nil ? "saved" : "not saved" } label: { Word(word, 24) }
    }
}

extension AppModel {
    func saveToMovies(_ session: Session) throws {
        let place = try Self.movie(session.startedAt, tagName(session))
        try? FileManager.default.removeItem(at: place)
        try FileManager.default.copyItem(at: files.video(session.id), to: place)
    }

    /// Somebody's video, because they asked for it.
    func saveToMovies(_ share: Feed.Share) async throws {
        let (loaded, response) = try await URLSession.shared.download(from: account.links(share.id).video)
        defer { try? FileManager.default.removeItem(at: loaded) }
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw ServerError(status: 0, message: "did not work") }
        let place = try Self.movie(Date(timeIntervalSince1970: share.startedAt / 1000), share.by.username)
        try? FileManager.default.removeItem(at: place)
        try FileManager.default.moveItem(at: loaded, to: place)
    }

    /// Movies/proveit 2026-12-22 14.05 chem.mp4
    private static func movie(_ start: Date, _ name: String?) throws -> URL {
        let time = DateFormatter()
        time.locale = Locale(identifier: "en_US_POSIX")
        time.dateFormat = "yyyy-MM-dd HH.mm"
        let safe = name?.replacing(/[\/\\:*?"<>|\p{Cc}]/, with: "-")
        try FileManager.default.createDirectory(at: .moviesDirectory, withIntermediateDirectories: true)
        return URL.moviesDirectory.appending(path: ["proveit", time.string(from: start), safe].compactMap { $0 }.joined(separator: " ") + ".mp4")
    }
}
