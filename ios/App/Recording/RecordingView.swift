import SwiftUI

struct RecordingView: View {
    @Environment(AppModel.self) private var model
    @State var dimmed = false
    @State private var brightness: CGFloat?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            // The reference has no notch. Move down just enough to clear it.
            let down = max(0, f.top - 44 * u)
            ZStack(alignment: .topLeading) {
                Color.black
                ClockFace(face: model.face, unit: u, outlined: dimmed)
                    .offset(y: down)
                    .contentShape(Rectangle())
                    .onTapGesture { dim(!dimmed) }
                    .accessibilityElement()
                    .accessibilityLabel(spokenTime)
                    .accessibilityHint(dimmed ? "brightens the screen" : "dims the screen")
                    .accessibilityAddTraits([.isButton, .updatesFrequently])

                if !dimmed, let group = model.together.group {
                    HStack(alignment: .firstTextBaseline) {
                        Text(model.voice.problem ?? model.voice.hears.map(\.username).joined(separator: "  "))
                            .font(.words(24 * u)).lineLimit(1).minimumScaleFactor(0.6).dynamicTypeSize(...DynamicTypeSize.xxLarge)
                        Spacer(minLength: 24 * u)
                        VoiceWords(group: group, unit: u, color: Palette.chalk, fromTheRight: true)
                    }
                    .foregroundStyle(Palette.chalk)
                    .padding(.horizontal, 26 * u)
                    .frame(width: f.size.width, height: f.size.height - 96 * u, alignment: .bottom)
                }
                if !dimmed {
                    HStack(alignment: .firstTextBaseline) {
                        if let word = model.face.onBreak ? "break" : model.currentTag {
                            Text(word).minimumScaleFactor(0.5).layoutPriority(-1)
                        }
                        Spacer(minLength: 12)
                        Button(model.face.paused ? "resume" : "pause") { model.togglePause() }.fixedSize()
                        Spacer(minLength: 12)
                        EndWord(unit: u) { model.end() }.fixedSize()
                    }
                    .buttonStyle(.plain)
                    .font(.big(52 * u))
                    .lineLimit(1)
                    .foregroundStyle(Palette.chalk)
                    .padding(.horizontal, 26 * u)
                    .frame(width: f.size.width, height: f.size.height - 34 * u, alignment: .bottom)
                }
            }
            .ignoresSafeArea()
        }
        .background(.black)
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            restore()
        }
        // Control Center and other apps should not find a dark screen.
        .onChange(of: phase) { _, now in
            if now == .active { if dimmed { lower() } } else { restore() }
        }
    }

    private var spokenTime: String {
        let f = model.face
        let time = Duration.seconds(Int(f.hours)! * 3600 + Int(f.minutes)! * 60)
            .formatted(.units(allowed: [.hours, .minutes], width: .wide))
        return "\(time), \(f.paused ? "paused" : f.onBreak ? "break" : "recording")"
    }

    private func dim(_ on: Bool) {
        dimmed = on
        on ? lower() : restore()
    }

    private var screen: UIScreen? {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.screen }.first
    }

    private func lower() {
        guard let screen, brightness == nil else { return }
        brightness = screen.brightness
        screen.brightness = min(screen.brightness, 0.05)
    }

    private func restore() {
        guard let brightness else { return }
        screen?.brightness = brightness
        self.brightness = nil
    }
}

/// Hours above minutes with the dot between them, at the reference's positions.
struct ClockFace: View {
    let face: AppModel.Face
    let unit: CGFloat
    let outlined: Bool

    var body: some View {
        // Two digits of hours leave less room beside them, so they and the dot
        // both get smaller.
        let narrow = face.hours.count > 1
        ZStack(alignment: .topLeading) {
            line(face.hours, size: narrow ? 340 : 452, baseline: 349.6)
            line(face.minutes, size: 452, baseline: 681.6)
            RecordingDot(blinks: !face.paused)
                .frame(width: (narrow ? 72 : 108) * unit, height: (narrow ? 72 : 108) * unit)
                .position(x: (narrow ? 330 : 280) * unit, y: 206 * unit)
        }
        .frame(width: 390 * unit, height: 720 * unit, alignment: .topLeading)
    }

    private func line(_ text: String, size: CGFloat, baseline: CGFloat) -> some View {
        let path = Glyphs(text, size: size * unit, tracking: -0.02).path
            .offsetBy(dx: 18 * unit, dy: baseline * unit)
        return ZStack {
            if outlined {
                path.stroke(Palette.chalk, lineWidth: 3 * unit)
                path.fill(.black)
            } else {
                path.fill(Palette.chalk)
            }
        }
    }
}

/// Ending takes a hold of about a second. A pen circle draws itself around the
/// word meanwhile, and the session ends when it closes. A quick tap only shows
/// `hold`.
struct EndWord: View {
    let unit: CGFloat
    let action: () -> Void
    private let seconds = 0.9

    @State private var drawn: CGFloat = 0
    @State private var hint = false

    var body: some View {
        Text(hint ? "hold" : "end")
            .background {
                Outline().trim(from: 0, to: drawn)
                    .stroke(Palette.chalk, style: StrokeStyle(lineWidth: 3 * unit, lineCap: .round))
                    .padding(.horizontal, -14 * unit).padding(.vertical, -2 * unit)
            }
            .contentShape(Rectangle().inset(by: -12))
            .onLongPressGesture(minimumDuration: seconds, maximumDistance: 60) {
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                action()
            } onPressingChanged: { pressing in
                if pressing {
                    withAnimation(.linear(duration: seconds)) { drawn = 1 }
                } else {
                    withAnimation(nil) { drawn = 0 }
                    showHint()
                }
            }
            .accessibilityElement()
            .accessibilityLabel("end")
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { action() } // a double tap is deliberate enough
    }

    private func showHint() {
        hint = true
        Task {
            try? await Task.sleep(for: .seconds(1.2))
            hint = false
        }
    }

    private struct Outline: Shape {
        func path(in rect: CGRect) -> Path {
            (Path(svg: PenCircles.all.small[1]) ?? Path()).applying(
                CGAffineTransform(translationX: rect.minX, y: rect.minY).scaledBy(x: rect.width / 200, y: rect.height / 100))
        }
    }
}
