import ProveitCore
import SwiftUI

/// The frame of every page about people: a big word, `back`, words on the left and
/// what was shared on the right.
private struct PeoplePage<Content: View, Right: View, Foot: View>: View {
    let title: String
    var hasRight = false, hasFoot = false
    let back: () -> Void
    @ViewBuilder let content: (CGFloat) -> Content // unit
    @ViewBuilder let right: (CGFloat) -> Right
    @ViewBuilder let foot: (CGFloat) -> Foot

    var body: some View {
        Sheet { u, size in
            if hasRight {
                right(u).frame(width: 600 * u).padding(.top, 160 * u)
                    .frame(width: size.width, height: size.height, alignment: .topTrailing)
            }
            Big(title, 118, 92, fits: 960).padding(.leading, 56 * u).padding(.top, 46 * u)
            Button(action: back) { Word("back", 22, underline: true) }.keyboardShortcut(.cancelAction)
                .padding(.top, 82 * u).padding(.trailing, 58 * u)
                .frame(width: size.width, alignment: .trailing)
            // The edges of the pen circles hang out to the left, so that padding is inside.
            ScrollView {
                VStack(alignment: .leading, spacing: 24 * u) { content(u) }
                    .padding(.leading, 58 * u).padding(.top, 10 * u).padding(.bottom, 26 * u)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.never)
            .scrollBounceBehavior(.basedOnSize)
            .frame(width: (hasRight ? 600 : 1140) * u)
            .padding(.top, 150 * u).padding(.bottom, (hasFoot ? 88 : 0) * u)
            .frame(height: size.height, alignment: .top)
            if hasFoot {
                foot(u).padding(.leading, 58 * u).padding(.bottom, 32 * u)
                    .frame(width: size.width, height: size.height, alignment: .bottomLeading)
            }
        }
    }
}

// Pages without a right half or a bottom line.
extension PeoplePage where Right == EmptyView, Foot == EmptyView {
    init(_ title: String, back: @escaping () -> Void, @ViewBuilder content: @escaping (CGFloat) -> Content) {
        self.init(title: title, back: back, content: content, right: { _ in EmptyView() }, foot: { _ in EmptyView() })
    }
}

extension PeoplePage where Foot == EmptyView {
    init(_ title: String, back: @escaping () -> Void, @ViewBuilder content: @escaping (CGFloat) -> Content, @ViewBuilder right: @escaping (CGFloat) -> Right) {
        self.init(title: title, hasRight: true, back: back, content: content, right: right, foot: { _ in EmptyView() })
    }
}

/// A word that only turns to another page.
private struct PageWord: View {
    let word: String
    var underline = false
    let go: () -> Void

    init(_ word: String, underline: Bool = false, go: @escaping () -> Void) {
        self.word = word
        self.underline = underline
        self.go = go
    }

    var body: some View { Button(action: go) { Word(word, 24, underline: underline) } }
}

private extension AppModel {
    func back() { if !path.isEmpty { path.removeLast() } }
}

/// Words next to each other, and more of them on the next line.
private struct Line<Content: View>: View {
    @Environment(\.unit) private var u
    @ViewBuilder let content: Content
    var body: some View { Flow(across: 34 * u, down: 4 * u) { content } }
}

/// Shared sessions along the right edge: the longer, the wider.
private struct ShareRows: View {
    let shares: [Feed.Share]
    var byName = true
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        let longest = max(shares.map(\.length).max() ?? 1, 1)
        ScrollView {
            LazyVStack(alignment: .trailing, spacing: 16 * u) {
                ForEach(shares) { share in
                    let name = byName ? share.by.username : Day(share.day)?.noon(.current).formatted(.dateTime.day().month(.abbreviated)).lowercased() ?? ""
                    Button { model.path.append(.share(share.id)) } label: {
                        HStack(spacing: 22 * u) {
                            VStack(alignment: .trailing, spacing: 0) { Big(name, 44, 44); Big(Words.length(share.length), 44, 44) }
                            RemoteStill(share: share.id).frame(width: max(24, 400 * share.length / longest) * u, height: 104 * u).clipped()
                        }
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel("\(name), \(Words.length(share.length))")
                }
            }
            .padding(.vertical, 26 * u)
            .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .scrollIndicators(.never)
        .scrollBounceBehavior(.basedOnSize)
    }
}

/// Asks the server again and again while a page is open.
private struct Reloads: ViewModifier {
    let every: Double
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        content.task {
            while !Task.isCancelled, !Demo.running {
                try? await model.account.loadFeed()
                try? await Task.sleep(for: .seconds(every))
            }
        }
    }
}

// MARK: signing in and friends

/// Signing in, then a name, then friends: one after the other in one place.
struct FriendsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if !model.account.isSignedIn {
            SignInView()
        } else if let me = model.account.me, me.username.isEmpty {
            PeoplePage("your name", back: model.back) { u in
                Entry(hint: "username", send: "take it", unit: u) { try await model.account.change(["username": .string($0)]) }.frame(width: 440 * u)
                Word("by taking it you accept the rules: be kind, film only yourself, nothing indecent", 22)
                PageWord("rules") { model.open("rules") }
            }
        } else {
            People()
        }
    }
}

private struct SignInView: View {
    @Environment(AppModel.self) private var model
    @State private var asked: (email: String, request: String)?
    @State private var typingServer = false

    var body: some View {
        let account = model.account
        if typingServer || account.address == nil {
            PeoplePage("server", back: { if typingServer { typingServer = false } else { model.back() } }) { u in
                Entry(hint: "server address", send: "use", unit: u, start: account.address?.absoluteString ?? "") { text in
                    guard account.setAddress(text) else { throw ServerError(status: 0, message: "not an address") }
                    typingServer = false
                }
                .frame(width: 440 * u)
                Word("friends and groups only work between people on the same server", 22)
            }
        } else if let sent = asked {
            PeoplePage("code", back: model.back) { u in
                Word("sent to \(sent.email)", 22)
                Entry(hint: "code", send: "sign in", unit: u) { code in
                    try await account.signIn(request: sent.request, code: code)
                    model.signedIn()
                }
                .frame(width: 440 * u)
                PageWord("another email") { asked = nil }
            }
            .id("code") // a fresh field, not the one with the email in it
        } else {
            PeoplePage("sign in", back: model.back) { u in
                Entry(hint: "email", send: "send code", unit: u) { asked = ($0, try await account.requestCode($0)) }.frame(width: 440 * u)
                Line {
                    PageWord("rules") { model.open("rules") }
                    PageWord("privacy") { model.open("privacy") }
                    PageWord("server") { typingServer = true }
                }
            }
        }
    }
}

private struct People: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let account = model.account, feed = account.feed
        PeoplePage(title: "friends", hasRight: true, hasFoot: true, back: model.back) { u in
            if !feed.friends.isEmpty, model.askAboutWorking {
                VStack(alignment: .leading, spacing: 0) {
                    Big("show friends when you work?", 56, 60)
                    Line {
                        ActionWord("yes", u) { try await model.showWorking(true) }
                        ActionWord("no", u) { try await model.showWorking(false) }
                    }
                }
            }
            ForEach(feed.asking) { person in
                HStack(spacing: 30 * u) {
                    Big(person.username, 56, 56)
                    ActionWord("add", u) { try await account.act("POST", "/friends/\(person.id)/accept") }
                    ActionWord("no", u) { try await account.act("DELETE", "/friends/\(person.id)") }
                    ActionWord("block", u, asks: "really block") { try await account.act("POST", "/blocks", ["user": .string(person.id)]) }
                }
            }
            if !feed.working.isEmpty { WorkingRows() }
            Line {
                ForEach(feed.friends) { person in PageWord(person.username) { model.path.append(.person(person.id)) } }
                PageWord("add", underline: true) { model.path.append(.addFriend) }
            }
            VStack(alignment: .leading, spacing: 0) {
                Big("groups", 56, 60)
                Line {
                    ForEach(feed.groups) { group in PageWord(group.name) { model.path.append(.group(group.id)) } }
                    PageWord("new", underline: true) { model.path.append(.newGroup) }
                }
            }
        } right: { _ in
            ShareRows(shares: feed.shares)
        } foot: { _ in
            PageWord("me") { model.path.append(.settings) }
        }
        .modifier(Reloads(every: 30))
        .task { if !Demo.running { try? await account.loadMe() } }
    }
}

/// Friends with a session running, with the clock they see: hours, dot, minutes.
private struct WorkingRows: View {
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        TimelineView(.periodic(from: .now, by: 5)) { context in
            VStack(alignment: .leading, spacing: 8 * u) {
                ForEach(model.account.feed.working) { w in
                    let t = w.running + (w.paused ? 0 : max(0, context.date.timeIntervalSince(model.account.feedTime)))
                    Button { model.path.append(.person(w.by.id)) } label: {
                        HStack(spacing: 8 * u) {
                            Big("\(Int(t) / 3600)", 80, 72)
                            RecordingDot(blinks: !w.paused).frame(width: 18 * u, height: 18 * u)
                            Big(String(format: "%02d", Int(t) / 60 % 60), 80, 72)
                            Big(w.by.username + (w.tag.isEmpty ? "" : ", \(w.tag)"), 44, 50).padding(.leading, 16 * u)
                        }
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel("\(w.by.username), \(w.tag), \(Words.length(t)), \(w.paused ? "paused" : "working now")")
                }
            }
        }
    }
}

struct AddFriendView: View {
    @Environment(AppModel.self) private var model
    @State private var asked = false

    var body: some View {
        let account = model.account
        PeoplePage(asked ? "asked" : "add", back: model.back) { u in
            Entry(hint: "your friend's code", send: "ask", unit: u, start: model.takeCode()) { code in
                try await account.act("POST", "/friends", ["code": .string(code)])
                asked = true
            }
            .frame(width: 440 * u)
            if let code = account.me?.code {
                VStack(alignment: .leading, spacing: 0) {
                    Word("your code", 22)
                    Big(code, 108, 96).textSelection(.enabled)
                    Line {
                        if let link = model.link("add/\(code)") { ShareLink(item: link) { Word("send it", 24) } }
                        ActionWord("new code", u) { try await account.change(["newCode": .bool(true)]) }
                    }
                }
                .padding(.top, 20 * u)
            }
        }
        .task { if !Demo.running { try? await account.loadMe() } }
    }
}

// MARK: groups

struct NewGroupView: View {
    @Environment(AppModel.self) private var model
    @State private var joins = false

    var body: some View {
        PeoplePage("group", back: model.back) { u in
            Line {
                Pick("new", 26, on: !joins, shape: 0) { joins = false }
                Pick("join", 26, on: joins, shape: 1) { joins = true }
            }
            Entry(hint: joins ? "group code" : "group name", send: joins ? "join" : "make", unit: u, start: model.takeCode()) { text in
                try await model.account.act("POST", joins ? "/groups/join" : "/groups", [joins ? "code" : "name": .string(text)])
                model.back()
            }
            .frame(width: 440 * u)
            .id(joins)
        }
        .onAppear { joins = model.hasCode }
    }
}

struct GroupView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var editing: Editing?
    private enum Editing { case name, removing, handing }

    var body: some View {
        let account = model.account, group = account.feed.groups.first { $0.id == id }, me = account.me?.id ?? ""
        PeoplePage(title: group?.name ?? "gone", hasRight: true, hasFoot: true, back: model.back) { u in
            if let group { members(group, me, u) }
        } right: { _ in
            ShareRows(shares: (account.feed.shares + account.feed.mine).filter { $0.groups.contains(id) && $0.ready }.sorted { $0.startedAt > $1.startedAt })
        } foot: { u in
            Line {
                if editing != nil {
                    PageWord("stop") { editing = nil }
                } else if let group, group.owner == me {
                    PageWord("rename") { editing = .name }
                    if group.members.count > 1 {
                        PageWord("remove") { editing = .removing }
                        PageWord("hand over") { editing = .handing }
                    }
                    ActionWord("delete", u, asks: "really delete") {
                        try await account.act("DELETE", "/groups/\(id)")
                        model.back()
                    }
                } else if group != nil {
                    ActionWord("leave", u, asks: "really leave") {
                        try await account.act("DELETE", "/groups/\(id)/members/\(me)")
                        model.back()
                    }
                }
            }
        }
        .modifier(Reloads(every: 4)) // somebody may open a room meanwhile
    }

    @ViewBuilder
    private func members(_ group: Feed.Group, _ me: String, _ u: CGFloat) -> some View {
        let account = model.account
        if editing == .name {
            Entry(hint: "group name", send: "rename", unit: u, start: group.name) {
                try await account.act("PATCH", "/groups/\(id)", ["name": .string($0)])
                editing = nil
            }
            .frame(width: 440 * u)
        }
        if editing == .removing { Big("remove who?", 56, 56) }
        if editing == .handing { Big("give it to who?", 56, 56) }
        Line {
            ForEach(group.members.filter { editing == nil || editing == .name || $0.id != me }) { person in
                switch editing {
                case .removing:
                    ActionWord(person.username, u, asks: "remove \(person.username)") {
                        try await account.act("DELETE", "/groups/\(id)/members/\(person.id)")
                        editing = nil
                    }
                case .handing:
                    ActionWord(person.username, u, asks: "give to \(person.username)") {
                        try await account.act("PATCH", "/groups/\(id)", ["owner": .string(person.id)])
                        editing = nil
                    }
                default:
                    PageWord(person.username) { if person.id != me { model.path.append(.person(person.id)) } }
                }
            }
        }
        if editing == nil {
            if let room = group.room, let first = room.people.first(where: { $0.id != me }) ?? room.people.first {
                VStack(alignment: .leading, spacing: 0) {
                    let others = room.people.count - 1
                    Big("\(first.username) \(others > 0 ? "+ \(others)" : "is") \(room.started ? "working" : "waiting")", 80, 80, fits: 530)
                    Word(room.words, 22)
                    SolidWord("join", u) { try await model.together.join(id) }.padding(.top, 10 * u)
                }
            } else {
                Button { model.path.append(.together(id)) } label: { Big("study together", 80, 80) }
            }
            VStack(alignment: .leading, spacing: 0) {
                Word("code", 22)
                Big(group.code, 56, 54).textSelection(.enabled)
                if let link = model.link("join/\(group.code)") { ShareLink(item: link) { Word("invite", 24) } }
            }
        }
    }
}

// MARK: one person, one session

struct PersonView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var nudged = false

    var body: some View {
        let account = model.account, feed = account.feed
        let friend = feed.friends.contains { $0.id == id }
        let person = (feed.friends + feed.groups.flatMap(\.members)).first { $0.id == id }
        PeoplePage(person?.username ?? "gone", back: model.back) { u in
            if person != nil, id != account.me?.id {
                Line {
                    if friend {
                        ActionWord(nudged ? "nudged" : "nudge", u) {
                            try await account.act("POST", "/nudges", ["to": .string(id)])
                            nudged = true
                        }
                        ActionWord("remove", u, asks: "really remove") {
                            try await account.act("DELETE", "/friends/\(id)")
                            model.back()
                        }
                    }
                    ActionWord("block", u, asks: "really block") {
                        try await account.act("POST", "/blocks", ["user": .string(id)])
                        model.back()
                    }
                    PageWord("report") { model.path.append(.report(user: id, share: nil)) }
                }
            }
        } right: { _ in
            ShareRows(shares: feed.shares.filter { $0.by.id == id }, byName: false)
        }
    }
}

/// Somebody's session, or one of mine that I shared.
struct SharedView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var video: URL?
    @State private var playing = false
    @State private var saved = false

    var body: some View {
        let account = model.account, share = account.feed.share(id)
        Sheet { u, size in
            if let share {
                Palette.night
                    .overlay {
                        if playing, let video {
                            Color.black
                            Player(url: video) { playing = false }.onTapGesture { playing = false }
                        } else { RemoteStill(share: id, empty: Palette.night) }
                    }
                    .clipped()
                    .padding(.top, 40 * u).padding(.bottom, 240 * u)
                VStack(alignment: .leading, spacing: 0) {
                    Big("\(share.by.username) \(Words.length(share.length))" + (share.tag.isEmpty ? "" : " of \(share.tag)"), 130, 110, fits: 1040)
                    Spacer(minLength: 0)
                    Line {
                        ActionWord(playing ? "stop" : "play", u) {
                            // A new link each time: they work for minutes only.
                            if !playing { video = try await account.links(id).video }
                            playing.toggle()
                        }
                        if share.by.id == account.me?.id {
                            Word("\(share.kudos) kudos", 24)
                            ActionWord("unshare", u, asks: "really unshare") {
                                if let session = share.session { model.uploader.cancelSharing(session) }
                                try await account.act("DELETE", "/shares/\(id)")
                                model.back()
                            }
                        } else {
                            ActionWord("kudos", u) { try await account.act(share.gaveKudos ? "DELETE" : "POST", "/shares/\(id)/kudos") }
                                .background { PenCircle(size: .small, shape: 2, shown: share.gaveKudos, scale: u) }
                                .accessibilityAddTraits(share.gaveKudos ? .isSelected : [])
                            ActionWord(saved ? "saved" : "save video", u) {
                                try await model.saveToMovies(share)
                                saved = true
                            }
                            PageWord("report") { model.path.append(.report(user: nil, share: id)) }
                        }
                    }
                }
                .padding(.leading, 54 * u).padding(.bottom, 32 * u)
                .frame(height: 208 * u, alignment: .topLeading)
                .frame(width: size.width, height: size.height, alignment: .bottomLeading)
            } else {
                Big("gone", 160, 140).padding(.leading, 54 * u).padding(.top, 80 * u)
            }
            Button { model.back() } label: { Word("back", 24, underline: true) }.keyboardShortcut(.cancelAction)
                .padding(.trailing, 56 * u).padding(.bottom, 32 * u)
                .frame(width: size.width, height: size.height, alignment: .bottomTrailing)
        }
    }
}

struct ReportView: View {
    let user: String?, share: String?
    @Environment(AppModel.self) private var model

    var body: some View {
        PeoplePage("report", back: model.back) { u in
            Entry(hint: "what is wrong", send: "send", unit: u) { reason in
                var body: [String: JSON] = ["reason": .string(reason)]
                if let user { body["user"] = .string(user) }
                if let share { body["share"] = .string(share) }
                try await model.account.act("POST", "/reports", body)
                model.back()
            }
            .frame(width: 440 * u)
            Word("a person reads it within a day", 22)
        }
    }
}

/// Who sees a session. Nobody, until somebody is picked here.
struct AudienceView: View {
    let session: Session
    let back: () -> Void
    @Environment(AppModel.self) private var model
    @State private var friends: Set<String> = []
    @State private var groups: Set<String> = []

    var body: some View {
        let account = model.account, feed = account.feed, old = feed.mine.first { $0.session == session.id }
        let job = model.uploader.job(session.id).flatMap { $0.friends == nil ? nil : $0 } // not one that only backs up
        PeoplePage("who sees it", back: back) { u in
            if feed.friends.isEmpty, feed.groups.isEmpty { Word("nobody yet. add friends first", 22) }
            if !feed.friends.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    Big("friends", 56, 60)
                    Line { ForEach(Array(feed.friends.enumerated()), id: \.element.id) { i, p in Pick(p.username, 26, on: friends.contains(p.id), shape: i) { friends.formSymmetricDifference([p.id]) } } }
                }
            }
            if !feed.groups.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    Big("groups", 56, 60)
                    Line { ForEach(Array(feed.groups.enumerated()), id: \.element.id) { i, g in Pick(g.name, 26, on: groups.contains(g.id), shape: i + 2) { groups.formSymmetricDifference([g.id]) } } }
                }
            }
            if !friends.isEmpty || !groups.isEmpty {
                SolidWord(old == nil ? "send" : "change", u) {
                    model.uploader.share(session, tag: model.tagName(session), friends: Array(friends), groups: Array(groups))
                    back()
                }
            }
            if let old {
                ActionWord("unshare", u, asks: "really unshare") {
                    model.uploader.cancelSharing(session.id)
                    try await account.act("DELETE", "/shares/\(old.id)")
                    back()
                }
            }
            if let job { Word(job.error ?? "sending", 22) }
        } right: { u in
            // What is sent is shown first: a screen may have something private on it.
            VStack(alignment: .leading, spacing: 18 * u) {
                Footage(still: Picture(contentsOfFile: model.files.still(session.id).path), video: nil, playing: .constant(false)).frame(height: 330 * u)
                Big(Words.length(session.length) + (model.tagName(session).map { " of \($0)" } ?? ""), 56, 64, fits: 560)
            }
            .padding(.top, 26 * u)
        }
        .task {
            if !Demo.running { try? await account.loadFeed() }
            let old = account.feed.mine.first { $0.session == session.id }, job = model.uploader.job(session.id)
            friends = Set(job?.friends ?? old?.friends ?? [])
            groups = Set(job?.groups ?? old?.groups ?? [])
        }
    }
}

// MARK: me

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var renaming = false

    var body: some View {
        let account = model.account
        PeoplePage(title: account.me?.username ?? "me", hasFoot: true, back: model.back) { u in
            if let me = account.me { mine(me, u) }
        } right: { _ in
            EmptyView()
        } foot: { u in
            HStack(spacing: 0) {
                Line {
                    PageWord("rename") { renaming = true }
                    ActionWord("export", u) { try await export() }
                    PageWord("rules") { model.open("rules") }
                    PageWord("privacy") { model.open("privacy") }
                    ActionWord("sign out", u, asks: "really sign out") { await account.signOut(); model.path = [] }
                    // Deletes what is on the server. Sessions on this Mac stay.
                    ActionWord("delete account", u, asks: "delete the account, shares and backups") {
                        try await account.deleteAccount()
                        model.path = []
                    }
                }
                Word(account.address?.host() ?? "", 22)
            }
            .frame(width: 1084 * u)
        }
        .task {
            guard !Demo.running else { return }
            try? await account.loadMe()
            try? await model.uploader.loadBackups()
        }
    }

    @ViewBuilder
    private func mine(_ me: Me, _ u: CGFloat) -> some View {
        let account = model.account, up = model.uploader
        Word(me.email, 22)
        if renaming {
            Entry(hint: "username", send: "rename", unit: u, start: me.username) {
                try await account.change(["username": .string($0)])
                renaming = false
            }
            .frame(width: 440 * u)
        }
        YesNo(title: "friends see when I work", yes: me.showsWorking) { try await model.showWorking($0) }
        YesNo(title: "nudges", yes: !me.refusesNudges) { try await account.change(["refusesNudges": .bool(!$0)]) }
        VStack(alignment: .leading, spacing: 0) {
            YesNo(title: "back up my lapses", yes: up.backsUp) {
                up.setBackup($0)
                if $0 { model.backUpSoon() }
            }
            let waiting = up.jobs.filter { $0.backup == true }.count, missing = up.missing(model.sessions)
            if let problem = up.problem { Word(problem, 22) } else if up.backsUp, waiting > 0 { Word("\(waiting) to go", 22) }
            Line {
                if let left = up.fetching { Word("getting \(left)", 24) } else if !missing.isEmpty { ActionWord("get \(missing.count) back", u) { try await up.bringBack(missing) } }
                if up.saved?.isEmpty == false {
                    ActionWord("delete backups", u, asks: "really delete backups") {
                        try await up.deleteBackups()
                        try await account.loadMe()
                    }
                }
            }
        }
        if me.usedBytes > 0 { Word("\(Int((me.usedBytes / 1e6).rounded(.up))) of \(Int(me.totalBytes / 1e6)) mb used", 22) }
        if !me.blocked.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Big("blocked", 44, 48)
                Line {
                    ForEach(me.blocked) { person in
                        ActionWord(person.username, u, asks: "unblock \(person.username)") {
                            try await account.act("DELETE", "/blocks/\(person.id)")
                            try await account.loadMe()
                        }
                    }
                }
            }
        }
    }

    /// Asks where to put the file.
    private func export() async throws {
        let file = try await model.account.export(), panel = NSSavePanel()
        panel.nameFieldStringValue = file.lastPathComponent
        guard panel.runModal() == .OK, let place = panel.url else { return }
        try? FileManager.default.removeItem(at: place)
        try FileManager.default.copyItem(at: file, to: place)
    }
}

private struct YesNo: View {
    let title: String, yes: Bool
    let set: (Bool) async throws -> Void
    @Environment(\.unit) private var u

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Big(title, 44, 48)
            HStack(spacing: 38 * u) {
                ActionWord("yes", u) { try await set(true) }.background { PenCircle(size: .small, shape: 0, shown: yes, scale: u) }.accessibilityAddTraits(yes ? .isSelected : [])
                ActionWord("no", u) { try await set(false) }.background { PenCircle(size: .small, shape: 1, shown: !yes, scale: u) }.accessibilityAddTraits(yes ? [] : .isSelected)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
    }
}

/// Nudges and kudos since last time, once.
struct NewsView: View {
    let nudges: [String], kudos: [String]
    let done: () -> Void

    var body: some View {
        Sheet { u, size in
            HStack(alignment: .top, spacing: 90 * u) {
                if !nudges.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        Wordmark(drawing: .full, height: 120 * u, writes: .always, label: "proveit???")
                        ForEach(nudges.prefix(6), id: \.self) { Big($0, 80, 84) }
                    }
                }
                if !kudos.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        Big("kudos", 160, 124)
                        ForEach(kudos.prefix(6), id: \.self) { Big($0, 80, 84) }
                    }
                }
            }
            .padding(.leading, 58 * u).padding(.top, 66 * u)
            SolidWord("ok", u) { done() }.keyboardShortcut(.defaultAction)
                .padding(.leading, 58 * u).padding(.bottom, 32 * u)
                .frame(width: size.width, height: size.height, alignment: .bottomLeading)
        }
    }
}

// MARK: studying together

/// `voice` and `mute`, and what went wrong.
struct VoiceLine: View {
    let group: String
    var color = Palette.ink
    @Environment(AppModel.self) private var model
    @Environment(\.unit) private var u

    var body: some View {
        HStack(spacing: 34 * u) {
            VoiceWords(group: group, unit: u, color: color)
            if let problem = model.voice.problem { Word(problem, 22) }
        }
    }
}

/// What it will be: the same choice as on the start screen. Also to change it while waiting.
struct TogetherView: View {
    let group: String
    @Environment(AppModel.self) private var model

    var body: some View {
        let waiting = model.together.room != nil
        PeoplePage("together", back: model.back) { u in
            ModePicker()
            SolidWord(waiting ? "change" : "open", u) {
                guard waiting else { return try await model.together.join(group) }
                try await model.together.change()
                model.back()
            }
        }
    }
}

/// Who is there, and the red circle. Anybody can start.
struct RoomView: View {
    let group: String
    @Environment(AppModel.self) private var model
    @State private var problem: String?

    var body: some View {
        let room = model.together.room, people = room?.people ?? []
        Sheet { u, size in
            // Clicking the time changes it, like the numbers on the start screen.
            Button { model.path.append(.together(group)) } label: { Big(room?.words ?? "", 118, 92) }
                .accessibilityHint("changes it")
                .padding(.leading, 56 * u).padding(.top, 46 * u)
            Button { model.together.leave() } label: { Word("leave", 22, underline: true) }
                .padding(.top, 82 * u).padding(.trailing, 58 * u)
                .frame(width: size.width, alignment: .trailing)
            // Many people get smaller names, in two columns.
            let many = people.count > 4, letters: CGFloat = many ? 72 : 118, rows = many ? 6 : 4
            HStack(alignment: .top, spacing: 60 * u) {
                ForEach(Array(stride(from: 0, to: people.count, by: rows)), id: \.self) { from in
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(people[from..<min(from + rows, people.count)]) { person in
                            HStack(alignment: .bottom, spacing: 18 * u) {
                                Big(person.username, letters, letters * 0.92)
                                if let says = voice(of: person, room) { Word(says, 22).padding(.bottom, letters * 0.1 * u) }
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                }
            }
            .padding(.leading, 58 * u).padding(.top, 178 * u)
            VStack(alignment: .leading, spacing: 8 * u) {
                if let problem { Word(problem, 22) }
                VoiceLine(group: group).frame(height: 44 * u)
            }
            .padding(.leading, 58 * u).padding(.bottom, 32 * u)
            .frame(width: size.width, height: size.height, alignment: .bottomLeading)
            StartCircle {
                Task { do { try await model.together.start() } catch { problem = (error as? ServerError)?.message ?? "did not work" } }
            }
            .frame(width: size.width, height: size.height, alignment: .bottomTrailing)
        }
    }

    /// My own is known right away, the others' from the server.
    private func voice(of person: Person, _ room: Room?) -> String? {
        let voice = model.voice
        if person.id == model.account.me?.id { return voice.isOn ? (voice.isMuted ? "muted" : "voice") : nil }
        return room?.voice?[person.id].map { $0 == "muted" ? "muted" : "voice" }
    }
}

/// The seconds until everybody starts. Minutes, for somebody waiting for the next block of a pomodoro.
struct CountdownView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Sheet { u, size in
            Color.black
            TimelineView(.periodic(from: .now, by: 0.05)) { context in
                let left = Demo.running ? 3 : max(1, Int((model.together.startsAt ?? .now).timeIntervalSince(context.date).rounded(.up)))
                Big(left < 100 ? "\(left)" : "\((left + 59) / 60)m", 740, 560, spacing: -0.02)
                    .frame(width: size.width).padding(.top, 62 * u)
                    .accessibilityLabel(left < 100 ? "starts in \(left) seconds" : "starts in \((left + 59) / 60) minutes")
            }
            if let group = model.together.group {
                VoiceLine(group: group, color: Palette.chalk)
                    .padding(.leading, 58 * u).padding(.bottom, 108 * u)
                    .frame(width: size.width, height: size.height, alignment: .bottomLeading)
            }
            HStack(spacing: 24 * u) {
                Text((model.together.room?.people ?? []).map(\.username).joined(separator: "  ")).lineLimit(1)
                Spacer(minLength: 0)
                Button("leave") { model.together.leave() }.fixedSize()
            }
            .font(.big(64 * u))
            .padding(.horizontal, 56 * u).padding(.bottom, 36 * u)
            .frame(width: size.width, height: size.height, alignment: .bottom)
        }
        .foregroundStyle(Palette.chalk)
    }
}
