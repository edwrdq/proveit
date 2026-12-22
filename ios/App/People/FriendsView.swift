import ProveitCore
import SwiftUI

/// Signing in, then a name, then friends. One page after the other in one place.
struct FriendsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if !model.account.isSignedIn {
            SignInView()
        } else if let me = model.account.me, me.username.isEmpty {
            NameView()
        } else {
            PeopleView()
        }
    }
}

struct SignInView: View {
    @Environment(AppModel.self) private var model
    @State private var asked: (email: String, request: String)?
    @State private var typingServer = false

    var body: some View {
        BigPage(title: typingServer || model.account.address == nil ? "server" : asked == nil ? "sign in" : "code") { u, _ in
            Group {
                if typingServer || model.account.address == nil {
                    VStack(alignment: .leading, spacing: 24 * u) {
                        Entry(hint: "server address", send: "use", unit: u, keyboard: .URL, start: model.account.address?.absoluteString ?? "") { text in
                            guard model.account.setAddress(text) else { throw ServerError(status: 0, message: "not an address") }
                            typingServer = false
                        }
                        Text("friends and groups only work between people on the same server").font(.words(20 * u))
                    }
                } else if let sent = asked {
                    VStack(alignment: .leading, spacing: 24 * u) {
                        Text("sent to \(sent.email)").font(.words(20 * u))
                        Entry(hint: "code", send: "sign in", unit: u, keyboard: .numberPad, content: .oneTimeCode) { code in
                            try await model.account.signIn(request: sent.request, code: code)
                            model.signedIn()
                        }
                        ActionWord("another email", u) { asked = nil }
                    }
                    .id("code") // a fresh field, not the one with the email in it
                } else {
                    VStack(alignment: .leading, spacing: 24 * u) {
                        Entry(hint: "email", send: "send code", unit: u, keyboard: .emailAddress, content: .emailAddress) { email in
                            asked = (email, try await model.account.requestCode(email))
                        }
                        Flow(across: 24 * u, down: 0) {
                            ActionWord("rules", u) { model.open("rules") }
                            ActionWord("privacy", u) { model.open("privacy") }
                            ActionWord("server", u) { typingServer = true }
                        }
                    }
                }
            }
            .padding(.horizontal, 26 * u)
        }
    }
}

private struct NameView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        BigPage(title: "your name") { u, _ in
            VStack(alignment: .leading, spacing: 24 * u) {
                Entry(hint: "username", send: "take it", unit: u) { try await model.account.change(["username": .string($0)]) }
                // Required by Apple before people can share anything.
                Text("by taking it you accept the rules: be kind, film only yourself, nothing indecent").font(.words(20 * u))
                ActionWord("rules", u) { model.open("rules") }
            }
            .padding(.horizontal, 26 * u)
        }
    }
}

private struct PeopleView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let account = model.account, feed = account.feed
        BigPage(title: "friends") { u, width in
            VStack(alignment: .leading, spacing: 26 * u) {
                Group {
                    // Asked once, when the first friend is there.
                    if !feed.friends.isEmpty, model.askAboutWorking {
                        VStack(alignment: .leading, spacing: 4 * u) {
                            BigLines(["show friends", "when you work?"], size: 56, unit: u, width: width - 52 * u)
                            Flow(across: 30 * u, down: 0) {
                                ActionWord("yes", u) { try await model.showWorking(true) }
                                ActionWord("no", u) { try await model.showWorking(false) }
                            }
                        }
                    }
                    ForEach(feed.asking) { person in
                        VStack(alignment: .leading, spacing: 0) {
                            BigLines([person.username], size: 56, unit: u, width: width - 52 * u)
                            Flow(across: 24 * u, down: 0) {
                                ActionWord("add", u) { try await account.act("POST", "/friends/\(person.id)/accept") }
                                ActionWord("no", u) { try await account.act("DELETE", "/friends/\(person.id)") }
                                ActionWord("block", u, asks: "really block") { try await account.act("POST", "/blocks", ["user": .string(person.id)]) }
                            }
                        }
                    }
                    WorkingRows(unit: u, width: width)
                    Flow(across: 30 * u, down: 4 * u) {
                        ForEach(feed.friends) { person in
                            Button { model.path.append(.person(person.id)) } label: { name(person.username, u) }
                        }
                        Button { model.path.append(.addFriend) } label: { name("add", u).underlined(offset: -3 * u) }
                    }
                    VStack(alignment: .leading, spacing: 6 * u) {
                        Text("groups").font(.big(56 * u))
                        Flow(across: 30 * u, down: 4 * u) {
                            ForEach(feed.groups) { group in
                                Button { model.path.append(.group(group.id)) } label: { name(group.name, u) }
                            }
                            Button { model.path.append(.newGroup) } label: { name("new", u).underlined(offset: -3 * u) }
                        }
                    }
                }
                .padding(.horizontal, 26 * u)
                ShareRows(shares: feed.shares, unit: u, width: width)
                ActionWord("me", u) { model.path.append(.settings) }.padding(.horizontal, 26 * u)
            }
        }
        .task { try? await account.loadFeed(); try? await account.loadMe() }
        .refreshable { try? await account.loadFeed() }
    }

    private func name(_ text: String, _ u: CGFloat) -> some View {
        Text(text).font(.words(28 * u)).lineLimit(1).frame(minHeight: 44 * u).contentShape(Rectangle())
    }
}

/// Friends with a session running, with the clock they see: hours, dot, minutes.
private struct WorkingRows: View {
    let unit: CGFloat, width: CGFloat
    @Environment(AppModel.self) private var model

    var body: some View {
        if !model.account.feed.working.isEmpty {
            TimelineView(.everyMinute) { context in
                VStack(alignment: .leading, spacing: 8 * unit) {
                    ForEach(model.account.feed.working) { w in
                        let t = w.running + (w.paused ? 0 : max(0, context.date.timeIntervalSince(model.account.feedTime)))
                        Button { model.path.append(.person(w.by.id)) } label: {
                            HStack(alignment: .center, spacing: 6 * unit) {
                                Text("\(Int(t) / 3600)")
                                RecordingDot(blinks: !w.paused).frame(width: 16 * unit, height: 16 * unit)
                                Text(String(format: "%02d", Int(t) / 60 % 60))
                                Text(w.by.username + (w.tag.isEmpty ? "" : ", \(w.tag)")).font(.big(38 * unit)).lineLimit(1).padding(.leading, 10 * unit)
                            }
                            .font(.big(72 * unit)).frame(height: 60 * unit).contentShape(Rectangle())
                            .accessibilityElement()
                            .accessibilityLabel("\(w.by.username), \(w.tag), \(Words.length(t)), \(w.paused ? "paused" : "working now")")
                        }
                    }
                }
            }
        }
    }
}

struct AddFriendView: View {
    @Environment(AppModel.self) private var model
    @State private var asked = false

    var body: some View {
        BigPage(title: asked ? "asked" : "add") { u, _ in
            VStack(alignment: .leading, spacing: 30 * u) {
                Entry(hint: "your friend's code", send: "ask", unit: u, start: model.takeCode()) { code in
                    try await model.account.act("POST", "/friends", ["code": .string(code)])
                    asked = true
                }
                if let code = model.account.me?.code {
                    VStack(alignment: .leading, spacing: 0) {
                        Text("your code").font(.words(22 * u))
                        Text(code).font(.big(80 * u)).textSelection(.enabled)
                            .accessibilityLabel(code.map(String.init).joined(separator: " "))
                        Flow(across: 24 * u, down: 0) {
                            if let link = model.link("add/\(code)") {
                                ShareLink(item: link) { Text("send it").font(.words(24 * u)).frame(minHeight: 44) }
                            }
                            ActionWord("new code", u) { try await model.account.change(["newCode": .bool(true)]) }
                        }
                    }
                }
            }
            .padding(.horizontal, 26 * u)
        }
        .task { try? await model.account.loadMe() }
    }
}

struct NewGroupView: View {
    @Environment(AppModel.self) private var model
    @State private var joins = false

    var body: some View {
        BigPage(title: "group") { u, _ in
            VStack(alignment: .leading, spacing: 30 * u) {
                HStack(spacing: 38 * u) {
                    pick("new", 0, !joins, u) { joins = false }
                    pick("join", 1, joins, u) { joins = true }
                }
                .padding(.leading, 14 * u)
                Entry(hint: joins ? "group code" : "group name", send: joins ? "join" : "make", unit: u, start: model.takeCode()) { text in
                    try await model.account.act("POST", joins ? "/groups/join" : "/groups", [joins ? "code" : "name": .string(text)])
                    model.path.removeLast()
                }
                .id(joins)
            }
            .padding(.horizontal, 26 * u)
        }
        .onAppear { joins = model.hasCode }
    }

    private func pick(_ word: String, _ i: Int, _ on: Bool, _ u: CGFloat, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(word).font(.words(22 * u)).frame(minHeight: 44 * u).contentShape(Rectangle())
                .background { PenCircle(size: .small, shape: i, shown: on, scale: u) }
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
