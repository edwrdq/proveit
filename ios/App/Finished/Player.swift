import AVFoundation
import SwiftUI

/// Plays a video in place, once, without controls. `ended` is called at the end.
struct Player: UIViewRepresentable {
    let url: URL
    let ended: () -> Void

    final class LayerView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var video: AVPlayerLayer { layer as! AVPlayerLayer }
        var observer: NSObjectProtocol?
    }

    func makeUIView(context _: Context) -> LayerView {
        let view = LayerView(), player = AVPlayer(url: url)
        view.video.player = player
        view.video.videoGravity = .resizeAspectFill
        view.observer = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: player.currentItem, queue: .main
        ) { _ in MainActor.assumeIsolated { ended() } }
        player.play()
        return view
    }

    func updateUIView(_: LayerView, context _: Context) {}

    static func dismantleUIView(_ view: LayerView, coordinator _: ()) {
        view.video.player?.pause()
        if let observer = view.observer { NotificationCenter.default.removeObserver(observer) }
    }
}
