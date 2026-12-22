import ProveitCore
import SwiftUI

struct PersonView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var nudged = false

    var body: some View {
        let account = model.account, feed = account.feed
        let friend = feed.friends.contains { $0.id == id }
        let person = (feed.friends + feed.groups.flatMap(\.members)).first { $0.id == id }
        BigPage(title: person?.username ?? "gone") { u, width in
            VStack(alignment: .leading, spacing: 26 * u) {
                if person != nil, id != account.me?.id {
                    Flow(across: 24 * u, down: 0) {
                        if friend {
                            ActionWord(nudged ? "nudged" : "nudge", u) {
                                try await account.act("POST", "/nudges", ["to": .string(id)])
                                nudged = true
                            }
                            ActionWord("remove", u, asks: "really remove") {
                                try await account.act("DELETE", "/friends/\(id)")
                                model.path.removeLast()
                            }
                        }
                        ActionWord("block", u, asks: "really block") {
                            try await account.act("POST", "/blocks", ["user": .string(id)])
                            model.path.removeLast()
                        }
                        ActionWord("report", u) { model.path.append(.report(user: id, share: nil)) }
                    }
                    .padding(.horizontal, 26 * u)
                }
                ShareRows(shares: feed.shares.filter { $0.by.id == id }, unit: u, width: width, byName: false)
            }
        }
    }
}

struct GroupView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var editing: Editing?
    enum Editing { case name, removing, handing }

    var body: some View {
        let account = model.account
        let group = account.feed.groups.first { $0.id == id }
        let mine = group?.owner == account.me?.id
        BigPage(title: group?.name ?? "gone") { u, width in
            if let group {
                VStack(alignment: .leading, spacing: 26 * u) {
                    Group {
                        if editing == .name {
                            Entry(hint: "group name", send: "rename", unit: u, start: group.name) {
                                try await account.act("PATCH", "/groups/\(id)", ["name": .string($0)])
                                editing = nil
                            }
                        }
                        if editing == .removing || editing == .handing {
                            Text(editing == .removing ? "remove who?" : "give it to who?").font(.big(56 * u))
                        }
                        Flow(across: 30 * u, down: 4 * u) {
                            ForEach(group.members.filter { editing == nil || $0.id != account.me?.id }) { person in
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
                                    ActionWord(person.username, u) { if person.id != account.me?.id { model.path.append(.person(person.id)) } }
                                }
                            }
                        }
                        if editing == nil { TogetherLine(group: group, unit: u, width: width) }
                        VStack(alignment: .leading, spacing: 0) {
                            Text("code").font(.words(22 * u))
                            Text(group.code).font(.big(56 * u)).textSelection(.enabled)
                            if let link = model.link("join/\(group.code)") {
                                ShareLink(item: link) { Text("invite").font(.words(24 * u)).frame(minHeight: 44) }
                            }
                        }
                    }
                    .padding(.horizontal, 26 * u)
                    ShareRows(shares: (account.feed.shares + account.feed.mine).filter { $0.groups.contains(id) && $0.ready }
                        .sorted { $0.startedAt > $1.startedAt }, unit: u, width: width)
                    Flow(across: 24 * u, down: 0) {
                        if editing != nil { ActionWord("stop", u) { editing = nil } }
                        if mine, editing == nil {
                            ActionWord("rename", u) { editing = .name }
                            if group.members.count > 1 {
                                ActionWord("remove", u) { editing = .removing }
                                ActionWord("hand over", u) { editing = .handing }
                            }
                            ActionWord("delete", u, asks: "really delete") {
                                try await account.act("DELETE", "/groups/\(id)")
                                model.path.removeLast()
                            }
                        } else if !mine {
                            ActionWord("leave", u, asks: "really leave") {
                                try await account.act("DELETE", "/groups/\(id)/members/\(account.me?.id ?? "")")
                                model.path.removeLast()
                            }
                        }
                    }
                    .padding(.horizontal, 26 * u)
                }
            }
        }
    }
}

/// Somebody's session: like the finished screen, with kudos.
struct SharedView: View {
    let id: String
    @Environment(AppModel.self) private var model
    @State private var playing: URL?
    @State private var word = "save video"

    var body: some View {
        GeometryReader { proxy in
            let f = Frame390(proxy), u = f.unit, account = model.account
            VStack(alignment: .leading, spacing: 0) {
                ZStack(alignment: .bottomLeading) {
                    RemoteStill(share: id, empty: Palette.night)
                    if let playing {
                        Player(url: playing) { self.playing = nil }.onTapGesture { self.playing = nil }
                    } else {
                        ActionWord("play", u) { playing = try await account.links(id).video }
                            .foregroundStyle(.white).padding(.leading, 26 * u).padding(.bottom, 20 * u)
                    }
                    LinkWord("back", size: 22 * u) { model.path.removeLast() }.foregroundStyle(.white)
                        .padding(.trailing, 26 * u).padding(.top, f.top)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                }
                .frame(width: f.size.width, height: f.size.height - 324 * u).clipped()
                if let share = account.feed.share(id) {
                    BigLines([share.by.username, Words.length(share.length) + (share.tag.isEmpty ? "" : " of \(share.tag)")],
                             size: 90, unit: u, width: f.size.width - 48 * u)
                        .padding(.leading, 24 * u).padding(.top, 24 * u)
                    Spacer(minLength: 0)
                    Flow(across: 24 * u, down: 0) {
                        if share.by.id == account.me?.id {
                            Text("\(share.kudos) kudos").font(.words(24 * u)).frame(minHeight: 44)
                            ActionWord("unshare", u, asks: "really unshare") {
                                try await account.act("DELETE", "/shares/\(id)")
                                model.path.removeLast()
                            }
                        } else {
                            ActionWord("kudos", u) { try await account.act(share.gaveKudos ? "DELETE" : "POST", "/shares/\(id)/kudos") }
                                .padding(.leading, 12 * u)
                                .background { PenCircle(size: .small, shape: 2, shown: share.gaveKudos, scale: u).padding(.leading, 12 * u) }
                                .accessibilityAddTraits(share.gaveKudos ? .isSelected : [])
                            ActionWord(word, u) { word = try await model.saveToPhotos(account.links(id).video) }
                            ActionWord("report", u) { model.path.append(.report(user: nil, share: id)) }
                        }
                    }
                    .padding(.horizontal, 26 * u).padding(.bottom, 32 * u)
                } else {
                    BigLines(["gone"], size: 118, unit: u, width: f.size.width - 48 * u).padding(24 * u)
                    Spacer()
                }
            }
            .frame(width: f.size.width, height: f.size.height)
            .ignoresSafeArea()
        }
        .foregroundStyle(Palette.ink)
        .background(Palette.paper)
    }
}

struct ReportView: View {
    let user: String?, share: String?
    @Environment(AppModel.self) private var model

    var body: some View {
        BigPage(title: "report") { u, _ in
            VStack(alignment: .leading, spacing: 24 * u) {
                Entry(hint: "what is wrong", send: "send", unit: u) { reason in
                    var body: [String: JSON] = ["reason": .string(reason)]
                    if let user { body["user"] = .string(user) }
                    if let share { body["share"] = .string(share) }
                    try await model.account.act("POST", "/reports", body)
                    model.path.removeLast()
                }
                Text("a person reads it within a day").font(.words(20 * u))
            }
            .padding(.horizontal, 26 * u)
        }
    }
}
