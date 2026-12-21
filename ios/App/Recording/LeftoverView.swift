import ProveitCore
import SwiftUI

/// The app was killed during a session. Carry on, or end it where it stopped.
struct LeftoverView: View {
    let session: Session
    @Environment(AppModel.self) private var model

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            VStack(alignment: .leading, spacing: 16 * u) {
                BigLines([Words.length(session.length)] + (model.tagName(session).map { ["of \($0)"] } ?? []),
                         size: 118, unit: u, width: f.size.width - 50 * u)
                Spacer()
                choice("carry on", u) { model.carryOn() }
                choice("end it", u) { model.endLeftover() }
            }
            .padding(.leading, 26 * u)
            .padding(.top, f.top + 20 * u)
            .padding(.bottom, 48 * u)
            .frame(width: f.size.width, height: f.size.height, alignment: .topLeading)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
    }

    private func choice(_ word: String, _ unit: CGFloat, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Text(word).font(.big(80 * unit)).contentShape(Rectangle()) }.buttonStyle(.plain)
    }
}
