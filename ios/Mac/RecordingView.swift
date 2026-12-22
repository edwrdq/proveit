import ProveitCore
import SwiftUI

/// Reference: design/screens/desktop-recording.png.
struct RecordingView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Sheet { u, size in
            let face = model.face, part: CGFloat = face.hours.count > 1 ? 0.76 : 1 // ten hours and more need smaller digits
            Color.black
            HStack(spacing: 34 * part * u) {
                Big(face.hours, 740 * part, 560 * part, spacing: -0.02)
                RecordingDot(blinks: !face.paused).frame(width: 140 * part * u, height: 140 * part * u)
                Big(face.minutes, 740 * part, 560 * part, spacing: -0.02)
            }
            .frame(width: size.width, height: 560 * u)
            .padding(.top, 62 * u)
            .accessibilityElement()
            .accessibilityLabel(face.spoken)
            .accessibilityAddTraits(.updatesFrequently)

            if let group = model.together.group {
                VoiceLine(group: group, color: Palette.chalk)
                    .padding(.leading, 58 * u).padding(.bottom, 108 * u)
                    .frame(width: size.width, height: size.height, alignment: .bottomLeading)
            }
            HStack(spacing: 24 * u) {
                Text(face.onBreak ? "break" : model.currentTag ?? "").lineLimit(1).layoutPriority(-1)
                Spacer(minLength: 0)
                Button("shrink") { model.small = true }.fixedSize()
                Spacer(minLength: 0)
                Button(face.paused ? "resume" : "pause") { model.togglePause() }.fixedSize()
                Spacer(minLength: 0)
                EndWord(unit: u) { model.end() }.fixedSize()
            }
            .font(.big(64 * u))
            .frame(height: 64 * u)
            .padding(.horizontal, 56 * u).padding(.bottom, 36 * u)
            .frame(width: size.width, height: size.height, alignment: .bottom)
        }
        .foregroundStyle(Palette.chalk)
    }
}

/// Reference: design/screens/desktop-corner-timer.png. Fills its own small window, 372 x 128.
struct CornerTimer: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Sheet(width: 372, height: 128) { u, size in
            let face = model.face, digits: CGFloat = face.hours.count > 1 ? 104 : 128
            Color.black
            DragsWindow()
            HStack(spacing: 0) {
                Button { model.small = false } label: {
                    HStack(spacing: 7 * u) {
                        Big(face.hours, digits, 128, spacing: -0.02)
                        RecordingDot(blinks: !face.paused).frame(width: 26 * u, height: 26 * u)
                        Big(face.minutes, digits, 128, spacing: -0.02)
                    }
                    .contentShape(Rectangle())
                }
                .accessibilityLabel(face.spoken).accessibilityHint("makes it big again")
                Spacer(minLength: 0)
                VStack(alignment: .leading, spacing: 0) {
                    Button { model.togglePause() } label: { Word(face.paused ? "resume" : "pause", 22) }
                    EndWord(unit: u * 0.7) { model.end() }.font(.words(22 * u)).frame(height: 44 * u)
                }
                .frame(width: 82 * u, alignment: .leading)
            }
            .padding(.leading, 22 * u).padding(.trailing, 26 * u)
            .frame(width: size.width, height: size.height)
        }
        .foregroundStyle(Palette.chalk)
        .buttonStyle(.plain)
    }
}

/// Lets a window without a title bar be moved by what lies behind its words.
private struct DragsWindow: NSViewRepresentable {
    final class Handle: NSView {
        override func mouseDown(with event: NSEvent) { window?.performDrag(with: event) }
        override func acceptsFirstMouse(for _: NSEvent?) -> Bool { true }
    }

    func makeNSView(context _: Context) -> Handle { Handle() }
    func updateNSView(_: Handle, context _: Context) {}
}

extension AppModel.Face {
    var spoken: String {
        let time = Duration.seconds(Int(hours)! * 3600 + Int(minutes)! * 60).formatted(.units(allowed: [.hours, .minutes], width: .wide))
        return "\(time), \(paused ? "paused" : onBreak ? "break" : "recording")"
    }
}

/// The app was closed or killed during a session. Carry on, or end it where it stopped.
struct LeftoverView: View {
    let session: Session
    @Environment(AppModel.self) private var model

    var body: some View {
        Sheet { u, size in
            let words = Words.length(session.length) + (model.tagName(session).map { " of \($0)" } ?? "")
            Big(words, 240, 200, fits: 1090).padding(.leading, 54 * u).padding(.top, 80 * u)
            VStack(alignment: .leading, spacing: 14 * u) {
                // Asks for the screen again, if that was filmed.
                Button { Task { _ = await model.camera.ready(); model.carryOn() } } label: { Big("carry on", 108, 100) }
                Button { model.endLeftover() } label: { Big("end it", 108, 100) }
            }
            .padding(.leading, 56 * u).padding(.bottom, 48 * u)
            .frame(width: size.width, height: size.height, alignment: .bottomLeading)
        }
    }
}

/// Reference: design/screens/desktop-finished.png.
struct FinishedView: View {
    let session: Session
    @Environment(AppModel.self) private var model
    @State private var playing = false
    @State private var choosing = false

    var body: some View {
        if choosing { AudienceView(session: session) { choosing = false } } else { page }
    }

    private var page: some View {
        Sheet { u, size in
            let state = model.maker.state(session.id)
            // The words keep their 240 at the bottom, and the footage gets the rest.
            Footage(still: Picture(contentsOfFile: model.files.still(session.id).path), video: model.files.video(session.id), playing: $playing)
                .overlay(alignment: .bottomTrailing) {
                    Wordmark(drawing: .short, height: 74 * u, color: .white, writes: .always).padding(.trailing, 44 * u).padding(.bottom, 158 * u)
                }
                .padding(.top, 40 * u).padding(.bottom, 240 * u)
            HStack(alignment: .top, spacing: 30 * u) {
                Big(Words.length(session.length) + (model.tagName(session).map { " of \($0)" } ?? ""), 178, 150, fits: size.width / u - 366)
                Spacer(minLength: 0)
                VStack(alignment: .leading, spacing: 6 * u) {
                    if state == .ready {
                        // The normal macOS share menu.
                        ShareLink(item: model.files.video(session.id)) {
                            Text("share").font(.words(26 * u)).foregroundStyle(Palette.paper)
                                .frame(width: 226 * u, height: 60 * u).background(Palette.ink)
                        }
                    }
                    HStack(spacing: 0) {
                        switch state {
                        case .ready: SaveVideo(session: session)
                        case .making: Word("making video", 24)
                        case .failed: Button { model.maker.make(session.id) } label: { Word("try again", 24) }
                        case .nothingFilmed: EmptyView()
                        }
                        Spacer(minLength: 0)
                        Button { model.done() } label: { Word("done", 24) }
                    }
                    if state == .ready {
                        HStack(spacing: 0) {
                            PlayWord(seconds: model.videoSeconds(session.id)) { playing.toggle() }
                            Spacer(minLength: 0)
                            if model.account.isSignedIn { Button { choosing = true } label: { Word("friends", 24) } }
                        }
                    }
                }
                .frame(width: 226 * u)
            }
            .padding(.leading, 54 * u).padding(.trailing, 56 * u)
            .frame(width: size.width, height: 208 * u, alignment: .top)
            .frame(width: size.width, height: size.height, alignment: .bottom)
        }
    }
}
