import ProveitCore
import SwiftUI

struct HistoryView: View {
    @Environment(AppModel.self) private var model
    @State var period = Period.week
    @State var offset = 0

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            let history = History(model.sessions, period: period, offset: offset, now: .now, calendar: .current)
            VStack(alignment: .leading, spacing: 0) {
                BigLines([Words.length(history.total)], size: 150, unit: u, width: f.size.width - 40 * u)
                    .padding(.leading, 24 * u)
                    .padding(.top, f.top)
                HStack(spacing: 38 * u) {
                    ForEach(Array(Period.allCases.enumerated()), id: \.element) { i, p in
                        Button { period = p; offset = 0 } label: {
                            Text(p.rawValue).font(.words(22 * u)).frame(minHeight: 44 * u).contentShape(Rectangle())
                                .background { PenCircle(size: .small, shape: i, shown: period == p, scale: u) }
                        }
                        .buttonStyle(.plain)
                        .layoutPriority(1) // before the empty space gets its share
                        .accessibilityAddTraits(period == p ? .isSelected : [])
                    }
                    Spacer(minLength: 0)
                    LinkWord("back", size: 22 * u) { model.path.removeLast() }.layoutPriority(1)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .padding(.leading, 40 * u)
                .padding(.trailing, 26 * u)
                .padding(.top, 34 * u)

                ScrollView {
                    Group {
                        switch period {
                        case .week: WeekRows(history: history, unit: u, width: f.size.width)
                        case .month: MonthRows(history: history, unit: u, width: f.size.width)
                        case .all: AllRows(history: history, unit: u, width: f.size.width)
                        }
                    }
                    .padding(.top, 24 * u)
                    if period != .all { turner(history, u) }
                    Color.clear.frame(height: 34 * u)
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollIndicators(.hidden)
            }
            .frame(width: f.size.width, height: f.size.height, alignment: .topLeading)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
    }

    /// `earlier` and `later`, below the days.
    private func turner(_ history: History, _ u: CGFloat) -> some View {
        let first = model.sessions.first?.day ?? "9999"
        return HStack {
            if history.entries[0].day.text > first { LinkWord("earlier", size: 22 * u) { offset -= 1 } }
            Spacer()
            if offset < 0 { LinkWord("later", size: 22 * u) { offset += 1 } }
        }
        .padding(.horizontal, 26 * u)
        .padding(.top, 20 * u)
    }
}

private struct WeekRows: View {
    let history: History
    let unit: CGFloat, width: CGFloat
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 10 * unit) {
            ForEach(history.entries) { entry in
                let name = entry.day.noon(.current).formatted(.dateTime.weekday(.abbreviated)).lowercased()
                switch entry.state {
                case .worked:
                    Button { model.path.append(.day(entry.day.text)) } label: {
                        HStack(spacing: 14 * unit) {
                            // 266 of 390 for the longest day, and never too thin to see.
                            Strip(sessions: entry.sessions, files: model.files, size: CGSize(
                                width: max(10, 266 / 390 * width * entry.total / max(history.longest, 1)), height: 70 * unit))
                            VStack(alignment: .leading, spacing: 0) {
                                Text(name).frame(height: 34 * unit)
                                Text(Words.length(entry.total)).frame(height: 34 * unit)
                            }
                            .fixedSize()
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                case .empty:
                    HStack(spacing: 16 * unit) {
                        Text(name)
                        Wordmark(drawing: .questions, height: 44 * unit, writes: .always, label: "nothing recorded")
                    }
                    .padding(.leading, 26 * unit)
                    .frame(height: 70 * unit)
                    .accessibilityElement(children: .combine)
                case .future:
                    Text(name).padding(.leading, 26 * unit).frame(height: 70 * unit)
                }
            }
        }
        .font(.big(38 * unit))
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A month: one line per week, seven columns. A day's strip fills its column in
/// proportion to the longest day, so a full column is the best day.
private struct MonthRows: View {
    let history: History
    let unit: CGFloat, width: CGFloat
    @Environment(AppModel.self) private var model

    var body: some View {
        let calendar = Calendar.current
        let first = history.entries[0].day.noon(calendar)
        let blanks = (calendar.component(.weekday, from: first) - calendar.firstWeekday + 7) % 7
        let cell = width / 7
        VStack(alignment: .leading, spacing: 14 * unit) {
            Text(first.formatted(.dateTime.month(.wide).year()).lowercased())
                .font(.big(38 * unit)).padding(.leading, 26 * unit)
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(cell), spacing: 0), count: 7), alignment: .leading, spacing: 8 * unit) {
                ForEach(0..<blanks, id: \.self) { _ in Color.clear.frame(height: 1) }
                ForEach(history.entries) { entry in
                    VStack(alignment: .leading, spacing: 2 * unit) {
                        Text("\(Int(entry.day.text.suffix(2))!)").font(.big(24 * unit)).padding(.leading, 6 * unit)
                        switch entry.state {
                        case .worked:
                            Strip(sessions: entry.sessions, files: model.files, size: CGSize(
                                width: max(6, cell * entry.total / max(history.longest, 1)), height: 46 * unit))
                        case .empty:
                            Wordmark(drawing: .questions, height: 22 * unit, writes: .always, label: "nothing recorded")
                                .padding(.leading, 6 * unit).frame(height: 46 * unit)
                        case .future:
                            Color.clear.frame(height: 46 * unit)
                        }
                    }
                    .frame(width: cell, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture { if entry.state == .worked { model.path.append(.day(entry.day.text)) } }
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel(entry.day.noon(calendar).formatted(date: .long, time: .omitted))
                    .accessibilityValue(entry.total > 0 ? Words.length(entry.total) : "")
                    .accessibilityAddTraits(entry.state == .worked ? .isButton : [])
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// All time: one row per month, newest first, drawn like the days of a week.
private struct AllRows: View {
    let history: History
    let unit: CGFloat, width: CGFloat
    @Environment(AppModel.self) private var model

    private struct Month: Identifiable {
        let id: String, sessions: [Session], total: TimeInterval
    }

    var body: some View {
        let months = Dictionary(grouping: history.entries) { String($0.day.text.prefix(7)) }
            .map { Month(id: $0.key, sessions: $0.value.flatMap(\.sessions), total: $0.value.reduce(0) { $0 + $1.total }) }
            .sorted { $0.id > $1.id }
        let longest = months.map(\.total).max() ?? 1
        LazyVStack(alignment: .leading, spacing: 10 * unit) {
            ForEach(months) { month in
                let name = Day(month.id + "-01")!.noon(.current).formatted(.dateTime.month(.abbreviated).year(.twoDigits)).lowercased()
                if month.sessions.isEmpty {
                    HStack(spacing: 16 * unit) {
                        Text(name)
                        Wordmark(drawing: .questions, height: 44 * unit, writes: .always, label: "nothing recorded")
                    }
                    .padding(.leading, 26 * unit).frame(height: 70 * unit)
                } else {
                    HStack(spacing: 14 * unit) {
                        Strip(sessions: sample(month.sessions), files: model.files, size: CGSize(
                            width: max(10, 250 / 390 * width * month.total / longest), height: 70 * unit))
                        VStack(alignment: .leading, spacing: 0) {
                            Text(name).frame(height: 34 * unit)
                            Text(Words.length(month.total)).frame(height: 34 * unit)
                        }
                        .fixedSize()
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
        .font(.big(38 * unit))
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// A strip has room for a few dozen slices, so a busy month shows some of its
    /// sessions, spread evenly.
    private func sample(_ sessions: [Session]) -> [Session] {
        let most = 12
        guard sessions.count > most else { return sessions }
        return (0..<most).map { sessions[$0 * sessions.count / most] }
    }
}
