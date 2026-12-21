import ActivityKit
import SwiftUI
import WidgetKit

// The entry point of the extension. iOS runs it to draw the lock screen and the
// Dynamic Island. It never talks to the app directly.
@main
struct ProveitWidgets: WidgetBundle {
    var body: some Widget { SessionWidget() }
}

struct SessionWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SessionActivity.self) { context in
            // The lock screen.
            HStack(alignment: .center, spacing: 14) {
                Dot(size: 30)
                Clock(state: context.state, over: context.isStale)
                    .font(.custom("SofiaSansExtraCondensed-ExtraBold", size: 72))
                Spacer(minLength: 12)
                if let tag = context.state.tag {
                    Text(tag)
                        .font(.custom("SofiaSansExtraCondensed-ExtraBold", size: 36))
                        .lineLimit(1)
                        .minimumScaleFactor(0.5)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 8)
            .foregroundStyle(Palette.paper)
            .activityBackgroundTint(.black)
            .activitySystemActionForegroundColor(Palette.paper)
        } dynamicIsland: { context in
            DynamicIsland {
                // Shown when the island is held down.
                DynamicIslandExpandedRegion(.leading) {
                    Dot(size: 26).padding(.leading, 8).frame(maxHeight: .infinity)
                }
                DynamicIslandExpandedRegion(.center) {
                    Clock(state: context.state, over: context.isStale)
                        .font(.custom("SofiaSansExtraCondensed-ExtraBold", size: 56))
                        .multilineTextAlignment(.center)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if let tag = context.state.tag {
                        Text(tag)
                            .font(.custom("SofiaSansExtraCondensed-ExtraBold", size: 26))
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                            .padding(.trailing, 8)
                            .frame(maxHeight: .infinity)
                    }
                }
            } compactLeading: {
                Dot(size: 12).padding(.leading, 4)
            } compactTrailing: {
                Clock(state: context.state, over: context.isStale)
                    .font(.custom("SofiaSans-Bold", size: 15))
                    .multilineTextAlignment(.trailing)
                    // A running Text takes all the width it can get.
                    .frame(maxWidth: 56)
            } minimal: {
                Dot(size: 12)
            }
        }
    }
}

/// Always solid: a Live Activity cannot blink.
private struct Dot: View {
    let size: CGFloat
    var body: some View {
        Circle().fill(Palette.red).frame(width: size, height: size).accessibilityHidden(true)
    }
}

private struct Clock: View {
    let state: SessionActivity.ContentState
    /// The timer has reached zero. The app may be asleep, so the system tells us.
    let over: Bool

    var body: some View {
        Group {
            if over {
                Text("done")
            } else if let frozen = state.frozen {
                Text(Duration.seconds(frozen), format: .time(pattern: frozen >= 3600 ? .hourMinuteSecond : .minuteSecond))
            } else if state.countsDown {
                // iOS moves these by itself, second by second, without waking us.
                Text(timerInterval: min(.now, state.anchor)...state.anchor, countsDown: true)
            } else {
                Text(timerInterval: state.anchor...state.anchor.addingTimeInterval(86400), countsDown: false)
            }
        }
        .monospacedDigit()
        .lineLimit(1)
        .foregroundStyle(Palette.paper)
    }
}
