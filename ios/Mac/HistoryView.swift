import ProveitCore
import SwiftUI

/// `back`, at the bottom left of history. Escape does the same.
private struct Back: View {
    @Environment(AppModel.self) private var model
    var body: some View {
        Button { model.path.removeLast() } label: { Word("back", 24, underline: true) }.keyboardShortcut(.cancelAction)
    }
}

/// Reference: design/screens/desktop-history.png, which has only the week. Month and all follow the iPhone's.
struct HistoryView: View {
    @Environment(AppModel.self) private var model
    @State var period = Period.week
    @State var offset = 0

    var body: some View {
        let history = History(model.sessions, period: period, offset: offset, now: .now, calendar: .current)
        Sheet { u, size in
            let total = Words.length(history.total).split(separator: " ").map(String.init)
            // Hundreds of hours need smaller digits.
            let digits = total.map { min(296, 296 * 440 / max(Glyphs($0, size: 296, tracking: -0.02).width, 1)) }.min() ?? 296
            VStack(alignment: .leading, spacing: 0) {
                ForEach(total, id: \.self) { Big($0, digits, 226 * digits / 296, spacing: -0.02) }
            }
            .accessibilityElement(children: .combine)
            .padding(.leading, 50 * u).padding(.top, 72 * u)

            HStack(spacing: 40 * u) {
                ForEach(Array(Period.allCases.enumerated()), id: \.element) { i, p in
                    Pick(p.rawValue, 24, on: period == p, shape: i) { period = p; offset = 0 }
                }
            }
            .padding(.leading, 70 * u).padding(.top, 586 * u)

            HStack(spacing: 40 * u) {
                Back()
                if period != .all {
                    if history.entries[0].day.text > model.sessions.first?.day ?? "9999" { Button { offset -= 1 } label: { Word("earlier", 24, underline: true) } }
                    if offset < 0 { Button { offset += 1 } label: { Word("later", 24, underline: true) } }
                }
            }
            .padding(.leading, 56 * u).padding(.top, 668 * u)

            ScrollView {
                Group {
                    switch period {
                    case .week: week(history, u)
                    case .month: MonthRows(history: history)
                    case .all: all(history, u)
                    }
                }
                .padding(.top, 62 * u).padding(.bottom, 26 * u)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.never)
            .scrollBounceBehavior(.basedOnSize)
            .padding(.leading, 500 * u)
        }
    }

    private func week(_ history: History, _ u: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 14 * u) {
            ForEach(history.entries) { e in
                DayRow(name: e.day.noon(.current).formatted(.dateTime.weekday(.abbreviated)).lowercased(), sessions: e.sessions,
                       total: e.total, longest: history.longest, future: e.state == .future) { model.path.append(.day(e.day.text)) }
            }
        }
    }

    /// One row per month, the newest first.
    private func all(_ history: History, _ u: CGFloat) -> some View {
        let months = Dictionary(grouping: history.entries) { String($0.day.text.prefix(7)) }.sorted { $0.key > $1.key }
        let longest = months.map { $0.value.reduce(0) { $0 + $1.total } }.max() ?? 1
        return LazyVStack(alignment: .leading, spacing: 14 * u) {
            ForEach(months, id: \.key) { month, days in
                let sessions = days.flatMap(\.sessions)
                // A strip has room for a few slices, so a busy month shows some of its sessions, spread evenly.
                let some = sessions.count > 12 ? (0..<12).map { sessions[$0 * sessions.count / 12] } : sessions
                DayRow(name: Day(month + "-01")!.noon(.current).formatted(.dateTime.month(.abbreviated).year(.twoDigits)).lowercased(),
                       sessions: some, total: days.reduce(0) { $0 + $1.total }, longest: longest, future: false, open: nil)
            }
        }
    }
}

/// One line: footage as wide as the time was long, and next to it the name and the time.
private struct DayRow: View {
    let name: String, sessions: [Session], total: TimeInterval, longest: TimeInterval, future: Bool
    let open: (() -> Void)?
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        if sessions.isEmpty {
            HStack(spacing: 20 * u) {
                Big(name, 46, 40)
                if !future { Wordmark(drawing: .questions, height: 56 * u, writes: .always, label: "nothing recorded") }
            }
            .frame(height: 84 * u)
            .accessibilityElement(children: .combine)
        } else if let open {
            Button(action: open) { row.contentShape(Rectangle()) }.accessibilityLabel("\(name), \(Words.length(total))")
        } else { row }
    }

    private var row: some View {
        HStack(spacing: 18 * u) {
            Strip(sessions: sessions, files: model.files, size: CGSize(width: max(14, 551 * total / max(longest, 1)) * u, height: 84 * u))
            VStack(alignment: .leading, spacing: 0) { Big(name, 46, 40); Big(Words.length(total), 46, 40) }
        }
    }
}

/// Seven columns. A day's strip fills its column in proportion to the best day.
private struct MonthRows: View {
    let history: History
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        let calendar = Calendar.current, first = history.entries[0].day.noon(calendar)
        let blanks = (calendar.component(.weekday, from: first) - calendar.firstWeekday + 7) % 7
        VStack(alignment: .leading, spacing: 10 * u) {
            Big(first.formatted(.dateTime.month(.wide).year()).lowercased(), 46, 44)
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(94 * u), spacing: 0), count: 7), alignment: .leading, spacing: 10 * u) {
                ForEach(0..<blanks, id: \.self) { _ in Color.clear.frame(height: 1) }
                ForEach(history.entries) { e in
                    VStack(alignment: .leading, spacing: 2 * u) {
                        Big("\(Int(e.day.text.suffix(2))!)", 30, 32)
                        switch e.state {
                        case .worked:
                            Button { model.path.append(.day(e.day.text)) } label: {
                                Strip(sessions: e.sessions, files: model.files, size: CGSize(width: max(8, 94 * e.total / max(history.longest, 1)) * u, height: 56 * u))
                            }
                            .accessibilityLabel("\(e.day.noon(calendar).formatted(date: .long, time: .omitted)), \(Words.length(e.total))")
                        case .empty:
                            Wordmark(drawing: .questions, height: 28 * u, writes: .always, label: "nothing recorded").frame(height: 56 * u, alignment: .top)
                        case .future: Color.clear.frame(height: 56 * u)
                        }
                    }
                    .frame(width: 94 * u, alignment: .leading)
                }
            }
        }
    }
}

/// The sessions of one day, one below the other, and what can be done with each.
struct DayView: View {
    let day: String
    @Environment(AppModel.self) private var model

    var body: some View {
        let sessions = model.sessions.filter { $0.day == day }, date = Day(day)!.noon(.current)
        Sheet { u, _ in
            VStack(alignment: .leading, spacing: 0) {
                Big(date.formatted(.dateTime.weekday(.abbreviated)).lowercased(), 190, 146, spacing: -0.02)
                Big(date.formatted(.dateTime.day().month(.abbreviated)).lowercased(), 190, 146, spacing: -0.02)
            }
            .padding(.leading, 50 * u).padding(.top, 72 * u)
            Back().padding(.leading, 56 * u).padding(.top, 668 * u)
            ScrollView {
                VStack(alignment: .leading, spacing: 34 * u) {
                    ForEach(sessions) { SessionPart(session: $0) }
                }
                .padding(.top, 62 * u).padding(.bottom, 60 * u)
                .frame(width: 644 * u, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.never)
            .padding(.leading, 500 * u)
        }
        .onChange(of: sessions.isEmpty) { _, empty in if empty { model.path.removeLast() } }
    }
}

private struct SessionPart: View {
    let session: Session
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u
    @State private var playing = false
    @State private var tagging = false
    @State private var deleting = false

    var body: some View {
        let state = model.maker.state(session.id)
        VStack(alignment: .leading, spacing: 0) {
            if state == .nothingFilmed { Palette.ink.frame(height: 84 * u) } else {
                Footage(still: Picture(contentsOfFile: model.files.still(session.id).path), video: model.files.video(session.id), playing: $playing).frame(height: 258 * u)
            }
            Big(Words.length(session.length) + (model.tagName(session).map { " of \($0)" } ?? ""), 80, 68, fits: 640).padding(.top, 14 * u)
            Flow(across: 28 * u, down: 0) {
                switch state {
                case .ready:
                    PlayWord(seconds: model.videoSeconds(session.id)) { playing.toggle() }
                    SaveVideo(session: session)
                    ShareLink(item: model.files.video(session.id)) { Word("share", 24) }
                    if model.account.isSignedIn { Button { model.path.append(.audience(session.id)) } label: { Word("friends", 24) } }
                case .making: Word("making video", 24)
                case .failed: Button { model.maker.make(session.id) } label: { Word("try again", 24) }
                case .nothingFilmed: EmptyView()
                }
                if !model.tags.isEmpty { Button { tagging.toggle() } label: { Word("tag", 24) } }
                // Asks once, in place: the word changes and wants a second click.
                Button { if deleting { model.delete(session) } else { deleting = true } } label: { Word(deleting ? "really delete" : "delete", 24) }
            }
            if tagging {
                Flow(across: 34 * u, down: 8 * u) {
                    ForEach(Array(model.tags.enumerated()), id: \.element.id) { i, tag in
                        let on = session.tagID == tag.id
                        Pick(tag.name, 24, on: on, shape: i) { model.retag(session, to: on ? nil : tag.id) }
                    }
                }
                .padding(.leading, 14 * u).padding(.top, 6 * u)
            }
        }
    }
}
