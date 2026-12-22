import ProveitCore
import SwiftUI

/// The card as it will be sent, what to send, and the iOS share sheet.
struct ShareView: View {
    let session: Session
    @Environment(AppModel.self) private var model
    @State private var shape = ShareCard.Shape.tall
    @State private var moving = false
    @State private var card: CGImage?
    @State private var working = false
    @State private var sheet: SharedFile?
    @State private var choosing = false

    struct SharedFile: Identifiable { let url: URL; var id: URL { url } }

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            VStack(alignment: .leading, spacing: 14 * u) {
                HStack {
                    if model.account.isSignedIn, model.maker.state(session.id) == .ready {
                        LinkWord(audience, size: 22 * u) { choosing = true }
                    }
                    Spacer()
                    LinkWord("back", size: 22 * u) { model.sharing = nil }
                }
                // Same height for both shapes, so the words below stay put.
                Color.clear.overlay {
                    if let card { Image(decorative: card, scale: 1).resizable().scaledToFit() }
                }
                HStack(spacing: 36 * u) {
                    pick("tall", 0, shape == .tall, u) { shape = .tall }
                    pick("square", 1, shape == .square, u) { shape = .square }
                }
                .padding(.leading, 14 * u)
                HStack(spacing: 36 * u) {
                    pick("picture", 2, !moving, u) { moving = false }
                    if model.maker.state(session.id) == .ready { pick("video", 3, moving, u) { moving = true } }
                    Spacer(minLength: 0)
                    Button { Task { await send() } } label: {
                        Text(working ? "wait" : "share").font(.words(24 * u)).foregroundStyle(Palette.paper)
                            .padding(.horizontal, 30 * u).frame(minHeight: 56 * u).background(Palette.ink)
                    }
                    .buttonStyle(.plain)
                    .disabled(working)
                }
                .padding(.leading, 14 * u)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .padding(.horizontal, 26 * u)
            .padding(.top, f.top)
            .padding(.bottom, 32 * u)
            .frame(width: f.size.width, height: f.size.height)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .task(id: shape) {
            let design = design, still = model.files.still(session.id)
            card = await Task.detached { design.image(footage: Film.thumbnail(still, longest: 1920)) }.value
        }
        .fullScreenCover(isPresented: $choosing) { AudienceView(session: session) }
        .sheet(item: $sheet) { ActivitySheet(file: $0.url).presentationDetents([.medium, .large]) }
    }

    /// `to friends`, or what became of it.
    private var audience: String {
        if let job = model.uploader.job(session.id) { return job.error ?? "sending" }
        return model.account.feed.mine.contains { $0.session == session.id } ? "shared" : "to friends"
    }

    private var design: ShareCard { ShareCard(length: session.length, tag: model.tagName(session), shape: shape) }

    private func pick(_ word: String, _ circle: Int, _ on: Bool, _ u: CGFloat, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(word).font(.words(22 * u)).frame(minHeight: 44 * u).contentShape(Rectangle())
                .background { PenCircle(size: .small, shape: circle, shown: on, scale: u) }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func send() async {
        working = true
        defer { working = false }
        let design = design, files = model.files, id = session.id, moving = moving
        let file = await Task.detached {
            try? moving ? await design.video(files.video(id)) : design.picture(files.still(id))
        }.value
        if let file { sheet = SharedFile(url: file) }
    }
}

/// The normal iOS share sheet, which belongs to UIKit.
struct ActivitySheet: UIViewControllerRepresentable {
    let file: URL
    func makeUIViewController(context _: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [file], applicationActivities: nil)
    }
    func updateUIViewController(_: UIActivityViewController, context _: Context) {}
}
