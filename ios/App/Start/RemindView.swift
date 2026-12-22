import ProveitCore
import SwiftUI
import UserNotifications

/// Which days, and when. No day picked means no reminders.
struct RemindView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var phase
    @State private var refused = false

    var body: some View {
        BigPage(title: "remind me") { u, _ in
            VStack(alignment: .leading, spacing: 26 * u) {
                Flow(across: 34 * u, down: 8 * u) {
                    ForEach(Array(days.enumerated()), id: \.element) { i, day in
                        let on = model.reminder.weekdays.contains(day)
                        Button {
                            model.remind { if on { $0.weekdays.remove(day) } else { $0.weekdays.insert(day) } }
                            if !on { Task { await ask() } }
                        } label: {
                            Text(Calendar.current.shortStandaloneWeekdaySymbols[day - 1].lowercased())
                                .font(.words(28 * u)).lineLimit(1).fixedSize().frame(minHeight: 44 * u).contentShape(Rectangle())
                                .background { PenCircle(size: .small, shape: i, shown: on, scale: u) }
                        }
                        .accessibilityLabel(Calendar.current.standaloneWeekdaySymbols[day - 1])
                        .accessibilityAddTraits(on ? .isSelected : [])
                    }
                }
                .padding(.leading, 12 * u)
                // The normal iOS wheel, which knows about 12 and 24 hours.
                DatePicker("time", selection: time, displayedComponents: .hourAndMinute)
                    .datePickerStyle(.wheel).labelsHidden()
                    .environment(\.colorScheme, .light)
                    .frame(maxWidth: .infinity)
                if refused {
                    ActionWord("allow notifications", u) { openURL(URL(string: UIApplication.openNotificationSettingsURLString)!) }
                } else {
                    Text("only on days you have not worked yet").font(.words(20 * u))
                }
            }
            .padding(.horizontal, 26 * u)
        }
        .task(id: phase) { refused = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .denied }
    }

    /// Starting with the day the week starts on here.
    private var days: [Int] { (0..<7).map { (Calendar.current.firstWeekday - 1 + $0) % 7 + 1 } }

    private var time: Binding<Date> {
        Binding {
            Calendar.current.date(bySettingHour: model.reminder.hour, minute: model.reminder.minute, second: 0, of: .now) ?? .now
        } set: { new in
            let c = Calendar.current.dateComponents([.hour, .minute], from: new)
            model.remind { $0.hour = c.hour!; $0.minute = c.minute! }
        }
    }

    private func ask() async {
        guard !Demo.running else { return }
        refused = await !model.allowNotifications()
    }
}
