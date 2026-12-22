import ProveitCore
import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var renaming = false
    @State private var file: ShareView.SharedFile?

    var body: some View {
        let account = model.account
        BigPage(title: account.me?.username ?? "me") { u, _ in
            VStack(alignment: .leading, spacing: 26 * u) {
                if let me = account.me {
                    Text(me.email).font(.words(22 * u)).lineLimit(1).minimumScaleFactor(0.5)
                    if renaming {
                        Entry(hint: "username", send: "rename", unit: u, start: me.username) {
                            try await account.change(["username": .string($0)])
                            renaming = false
                        }
                    }
                    either("friends see when I work", "yes", "no", me.showsWorking, u) { try await model.showWorking($0) }
                    either("nudges", "yes", "no", !me.refusesNudges, u) { try await account.change(["refusesNudges": .bool(!$0)]) }
                    backup(u)
                    if me.usedBytes > 0 {
                        Text("\(Int((me.usedBytes / 1e6).rounded(.up))) of \(Int(me.totalBytes / 1e6)) mb used").font(.words(22 * u))
                    }
                    if !me.blocked.isEmpty {
                        VStack(alignment: .leading, spacing: 0) {
                            Text("blocked").font(.big(38 * u))
                            ForEach(me.blocked) { person in
                                ActionWord(person.username, u, asks: "unblock \(person.username)") {
                                    try await account.act("DELETE", "/blocks/\(person.id)")
                                    try await account.loadMe()
                                }
                            }
                        }
                    }
                }
                Flow(across: 24 * u, down: 0) {
                    ActionWord("rename", u) { renaming = true }
                    ActionWord("export", u) { file = .init(url: try await account.export()) }
                    ActionWord("rules", u) { model.open("rules") }
                    ActionWord("privacy", u) { model.open("privacy") }
                    ActionWord("sign out", u, asks: "really sign out") { await account.signOut(); model.path = [] }
                }
                VStack(alignment: .leading, spacing: 0) {
                    Text(account.address?.host() ?? "").font(.words(22 * u))
                    Text("to use another server, sign out first").font(.words(18 * u))
                }
                // Deletes what is on the server. Sessions on the phone stay.
                ActionWord("delete account", u, asks: "delete the account, shares and backups") {
                    try await account.deleteAccount()
                    model.path = []
                }
            }
            .padding(.horizontal, 26 * u)
        }
        .sheet(item: $file) { ActivitySheet(file: $0.url).presentationDetents([.medium, .large]) }
        .task {
            try? await account.loadMe()
            try? await model.uploader.loadBackups()
        }
    }

    private func backup(_ u: CGFloat) -> some View {
        let up = model.uploader, waiting = up.jobs.filter { $0.backup == true }.count, missing = up.missing(model.sessions)
        return VStack(alignment: .leading, spacing: 0) {
            either("back up my lapses", "yes", "no", up.backsUp, u) {
                up.setBackup($0)
                if $0 { model.backUpSoon() }
            }
            if let problem = up.problem {
                Text(problem).font(.words(22 * u))
            } else if up.backsUp, waiting > 0 {
                Text("\(waiting) to go").font(.words(22 * u))
            }
            if let left = up.fetching {
                Text("getting \(left)").font(.words(24 * u)).frame(minHeight: 44)
            } else if !missing.isEmpty {
                ActionWord("get \(missing.count) back", u) { try await up.bringBack(missing) }
            }
            if up.saved?.isEmpty == false {
                ActionWord("delete backups", u, asks: "really delete backups") {
                    try await up.deleteBackups()
                    try await model.account.loadMe()
                }
            }
        }
    }

    private func either(_ title: String, _ a: String, _ b: String, _ isA: Bool, _ u: CGFloat, _ set: @escaping (Bool) async throws -> Void) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).font(.big(38 * u))
            HStack(spacing: 38 * u) {
                ActionWord(a, u) { try await set(true) }.background { PenCircle(size: .small, shape: 0, shown: isA, scale: u) }
                    .accessibilityAddTraits(isA ? .isSelected : [])
                ActionWord(b, u) { try await set(false) }.background { PenCircle(size: .small, shape: 1, shown: !isA, scale: u) }
                    .accessibilityAddTraits(isA ? [] : .isSelected)
            }
            .padding(.leading, 14 * u)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
    }
}

/// Who sees a session. Reached from the share page.
struct AudienceView: View {
    let session: Session
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var friends: Set<String> = []
    @State private var groups: Set<String> = []

    var body: some View {
        let account = model.account, feed = account.feed
        let old = feed.mine.first { $0.session == session.id }
        BigPage(title: "who sees it") { u, _ in
            VStack(alignment: .leading, spacing: 30 * u) {
                if feed.friends.isEmpty, feed.groups.isEmpty {
                    Text("nobody yet. add friends first").font(.words(22 * u))
                }
                Flow(across: 34 * u, down: 8 * u) {
                    ForEach(Array(feed.friends.enumerated()), id: \.element.id) { i, p in word(p.username, i, $friends, p.id, u) }
                }
                Flow(across: 34 * u, down: 8 * u) {
                    ForEach(Array(feed.groups.enumerated()), id: \.element.id) { i, g in word(g.name, i + 1, $groups, g.id, u) }
                }
                HStack(spacing: 24 * u) {
                    Button {
                        model.uploader.share(session, tag: model.tagName(session), friends: Array(friends), groups: Array(groups))
                        dismiss()
                    } label: {
                        Text(old == nil ? "send" : "change").solidButton(u)
                    }
                    .disabled(friends.isEmpty && groups.isEmpty)
                    if let old {
                        ActionWord("unshare", u, asks: "really unshare") {
                            model.uploader.cancelSharing(session.id)
                            try await account.act("DELETE", "/shares/\(old.id)")
                            dismiss()
                        }
                    }
                }
            }
            .padding(.leading, 40 * u).padding(.trailing, 26 * u)
        }
        .task {
            try? await account.loadFeed()
            if let old = account.feed.mine.first(where: { $0.session == session.id }) {
                friends = Set(old.friends)
                groups = Set(old.groups)
            }
        }
    }

    private func word(_ text: String, _ i: Int, _ set: Binding<Set<String>>, _ id: String, _ u: CGFloat) -> some View {
        let on = set.wrappedValue.contains(id)
        return Button { if on { set.wrappedValue.remove(id) } else { set.wrappedValue.insert(id) } } label: {
            Text(text).font(.words(28 * u)).lineLimit(1).frame(minHeight: 44 * u).contentShape(Rectangle())
                .background { PenCircle(size: .small, shape: i, shown: on, scale: u) }
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// Nudges and kudos that came in, shown once when the app opens. Any tap goes on.
struct NewsView: View {
    let nudges: [String], kudos: [String]
    let done: () -> Void

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit
            VStack(alignment: .leading, spacing: 20 * u) {
                if !nudges.isEmpty {
                    // The nudge itself: the wordmark with its question marks.
                    Wordmark(drawing: .full, height: 92 * u, writes: .always, label: "proveit???")
                    ForEach(nudges, id: \.self) { BigLines([$0], size: 80, unit: u, width: f.size.width - 52 * u) }
                }
                if !kudos.isEmpty {
                    Text("kudos").font(.big(118 * u)).padding(.top, 20 * u)
                    ForEach(kudos, id: \.self) { BigLines([$0], size: 56, unit: u, width: f.size.width - 52 * u) }
                }
            }
            .padding(.horizontal, 26 * u).padding(.top, f.top + 30 * u)
            .frame(width: f.size.width, height: f.size.height, alignment: .topLeading)
            .contentShape(Rectangle())
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
        .onTapGesture(perform: done)
        .accessibilityAction(.default, done)
    }
}
