import ProveitCore
import SwiftUI

/// The sessions of one day, one below the other: footage, length and tag, and
/// what can be done with it.
struct DayView: View {
    let day: String
    @Environment(AppModel.self) private var model
    @State private var deleting: String?

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            let list = model.sessions.filter { $0.day == day }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(Day(day)!.noon(.current).formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated)).lowercased())
                            .font(.big(56 * u)).lineLimit(1).minimumScaleFactor(0.5)
                        Spacer()
                        LinkWord("back", size: 22 * u) { model.path.removeLast() }
                    }
                    .padding(.horizontal, 26 * u)
                    .padding(.top, f.top)
                    .padding(.bottom, 14 * u)

                    ForEach(list) { session in
                        if model.maker.state(session.id) != .nothingFilmed {
                            Footage(session: session, unit: u).frame(width: f.size.width, height: 300 * u)
                        } else {
                            Strip(sessions: [session], files: model.files, size: CGSize(width: f.size.width, height: 70 * u))
                        }
                        BigLines([Words.length(session.length) + (model.tagName(session).map { " of \($0)" } ?? "")],
                                 size: 72, unit: u, width: f.size.width - 52 * u)
                            .padding(.leading, 26 * u).padding(.top, 14 * u)
                        actions(session, u).padding(.horizontal, 26 * u).padding(.bottom, 26 * u)
                    }
                }
                .padding(.bottom, 34 * u)
            }
            .scrollIndicators(.hidden)
            .ignoresSafeArea()
            .onChange(of: list.isEmpty) { _, empty in if empty { model.path.removeLast() } }
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
    }

    private func actions(_ session: Session, _ u: CGFloat) -> some View {
        Flow(across: 24 * u, down: 0) {
            if model.maker.state(session.id) == .ready {
                SaveVideo(session: session, size: 20 * u)
            }
            Button { model.share(session) } label: { word("share", u) }
            Menu {
                ForEach(model.tags) { tag in
                    Button { model.retag(session, to: tag.id) } label: {
                        if tag.id == session.tagID { Label(tag.name, systemImage: "checkmark") } else { Text(tag.name) }
                    }
                }
            } label: { word("tag", u) }
            // Asks once, in place: the word changes and wants a second tap.
            Button {
                if deleting == session.id { model.delete(session) } else { deleting = session.id }
            } label: { word(deleting == session.id ? "really delete" : "delete", u) }
        }
        .buttonStyle(.plain)
    }

    private func word(_ text: String, _ u: CGFloat) -> some View {
        Text(text).font(.words(20 * u)).frame(minHeight: 56).contentShape(Rectangle())
    }
}
