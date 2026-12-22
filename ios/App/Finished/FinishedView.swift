import ProveitCore
import SwiftUI

struct FinishedView: View {
    let session: Session
    @Environment(AppModel.self) private var model

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            VStack(alignment: .leading, spacing: 0) {
                Footage(session: session, unit: u)
                    .frame(width: f.size.width, height: f.size.height - 324 * u)
                BigLines([Words.length(session.length)] + (model.tagName(session).map { ["of \($0)"] } ?? []),
                         size: 118, unit: u, width: f.size.width - 48 * u)
                    .padding(.leading, 24 * u)
                    .padding(.top, 24 * u)
                Spacer(minLength: 0)
                HStack {
                    Button { model.share(session) } label: {
                        Text("share").solidButton(u)
                    }
                    .buttonStyle(.plain)
                    Spacer()
                    SaveVideo(session: session, size: 22 * u)
                    Spacer()
                    Button { model.done() } label: {
                        Text("done").font(.words(22 * u)).frame(minHeight: 56 * u).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge) // three words have to fit
                .padding(.horizontal, 26 * u)
                .padding(.bottom, 32 * u)
            }
            .frame(width: f.size.width, height: f.size.height)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .statusBarHidden()
    }
}
