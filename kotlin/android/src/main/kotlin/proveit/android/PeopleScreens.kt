package proveit.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import java.net.URI
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import proveit.*
import proveit.ui.*
import proveit.ui.Choice
import proveit.ui.Page
import proveit.ui.People
import proveit.Words as Times

private fun body(key: String, value: String): JsonObject = buildJsonObject { put(key, value) }

/** Asks the server again while a page is open. */
@Composable
private fun Reload(model: Model, every: Long) = LaunchedEffect(model.front) {
    while (model.front && !model.people.pretending) { withContext(Dispatchers.IO) { runCatching { model.people.account.loadFeed() } }; delay(every) }
}

/** Signing in, then a name, then friends: one after the other in one place. */
@Composable
fun FriendsScreen(model: Model) {
    val people = model.people; val me = people.me
    if (!people.signedIn) SignIn(model)
    else if (me != null && me.username.isEmpty()) BigPage("your name") {
        Margin(24) {
            Entry("username", "take it", width = 338) { people.account.change(body("username", it)) }
            // Required by the stores before people can share anything.
            Words("by taking it you accept the rules: be kind, film only yourself, nothing indecent", 20, line = 26, wrap = true)
            PageWord("rules", 24) { model.web("rules") }
        }
    } else Friends(model)
}

@Composable
private fun SignIn(model: Model) {
    val people = model.people; val account = people.account
    var asked by remember { mutableStateOf<Pair<String, String>?>(null) } // email, request
    var typing by remember { mutableStateOf(false) }
    val sent = asked; val server = typing || people.address == null
    BigPage(if (server) "server" else if (sent != null) "code" else "sign in") {
        Margin(24) {
            if (server) {
                Entry("server address", "use", people.address.orEmpty(), width = 338, keyboard = KeyboardType.Uri) { if (!account.setAddress(it)) throw ServerError(0, "not an address"); typing = false }
                Words("friends and groups only work between people on the same server", 20, line = 26, wrap = true)
            } else if (sent != null) key("code") {
                Words("sent to ${sent.first}", 20, wrap = true)
                Entry("code", "sign in", digits = true, width = 338) { account.signIn(sent.second, it); people.refresh { false } }
                PageWord("another email", 24) { asked = null }
            } else key("email") {
                Entry("email", "send code", width = 338, keyboard = KeyboardType.Email) { asked = it to account.requestCode(it) }
                Flow { PageWord("rules", 24) { model.web("rules") }; PageWord("privacy", 24) { model.web("privacy") }; PageWord("server", 24) { typing = true } }
            }
        }
    }
}

@Composable
private fun Friends(model: Model) {
    val people = model.people; val account = people.account; val feed = people.feed
    Reload(model, 30_000)
    BigPage("friends") { f ->
        Margin {
            // Asked once, when the first friend is there.
            if (feed.friends.isNotEmpty() && people.asksAboutWorking) Column {
                BigLines(listOf("show friends", "when you work?"), 56, f.width - 52.u)
                Flow(30) { Act("yes") { people.showWorking(true) }; Act("no") { people.showWorking(false) } }
            }
            for (p in feed.asking) key(p.id) {
                Column {
                    BigLines(listOf(p.username), 56, f.width - 52.u)
                    Flow { Act("add") { account.act("POST", "/friends/${p.id}/accept") }; Act("no") { account.act("DELETE", "/friends/${p.id}") }; Act("block", "really block") { account.act("POST", "/blocks", body("user", p.id)) } }
                }
            }
            Working(model)
            Flow(30, 4) { for (p in feed.friends) key(p.id) { PageWord(p.username, 28) { model.go(Page.Someone(p.id)) } }; PageWord("add", 28, true) { model.go(Page.AddFriend) } }
            Column(verticalArrangement = Arrangement.spacedBy(6.u)) {
                Big("groups", 56, 60)
                Flow(30, 4) { for (g in feed.groups) key(g.id) { PageWord(g.name, 28) { model.go(Page.Group(g.id)) } }; PageWord("new", 28, true) { model.go(Page.NewGroup) } }
            }
        }
        Shares(model, feed.shares)
        Margin { PageWord("me", 24) { model.go(Page.Settings) } }
    }
}

/** Friends with a session running, with the clock they see: hours, dot, minutes. */
@Composable
private fun Working(model: Model) {
    val feed = model.people.feed
    if (feed.working.isEmpty()) return
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(5000); value = System.currentTimeMillis() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.u)) {
        for (w in feed.working) key(w.by.id) {
            val t = w.running + if (w.paused) 0.0 else maxOf(0L, now - model.people.feedTime) / 1000.0
            Press("${w.by.username}, ${w.tag}, ${Times.length(t)}, ${if (w.paused) "paused" else "working now"}", { model.go(Page.Someone(w.by.id)) }) {
                Row(Modifier.height(60.u).clearAndSetSemantics {}, Arrangement.spacedBy(6.u), Alignment.CenterVertically) {
                    Big("${t.toInt() / 3600}", 72, 60); RecordingDot(!w.paused, Modifier.size(16.u)); Big("%02d".format(t.toInt() / 60 % 60), 72, 60)
                    Big(w.by.username + if (w.tag.isEmpty()) "" else ", ${w.tag}", 38, 44, Modifier.padding(start = 10.u))
                }
            }
        }
    }
}

/** Shared sessions, drawn like days in history: the longer, the wider. [byName]: whose it is, or on a person's own page, when it was. */
@Composable
fun Shares(model: Model, shares: List<Feed.Share>, byName: Boolean = true) {
    val longest = shares.maxOfOrNull { it.length } ?: 1.0
    if (shares.isNotEmpty()) Column(Modifier.padding(vertical = 26.u), Arrangement.spacedBy(10.u)) {
        for (s in shares) key(s.id) {
            val name = if (byName) s.by.username else runCatching { LocalDate.parse(s.day).words("d MMM") }.getOrDefault("")
            Press("$name, ${Times.length(s.length)}", { model.go(Page.Shared(s.id)) }, Modifier.fillMaxWidth()) {
                Row(Modifier.height(70.u), Arrangement.spacedBy(14.u), Alignment.CenterVertically) {
                    Filled(remoteStill(model.people, s.id), Modifier.width((230 * s.length / maxOf(longest, 1.0)).coerceAtLeast(24.0).u).fillMaxHeight())
                    Column { Big(name, 38, 34); Big(Times.length(s.length), 38, 34) }
                }
            }
        }
    } else Spacer(Modifier.height(26.u))
}

@Composable
fun AddFriendScreen(model: Model) {
    val people = model.people
    var asked by remember { mutableStateOf(false) }
    val start = remember { model.takeCode() }
    LaunchedEffect(Unit) { if (!people.pretending) people.later { people.account.loadMe() } }
    BigPage(if (asked) "asked" else "add") { f ->
        Margin(30) {
            Entry("your friend's code", "ask", start, width = 338) { people.account.act("POST", "/friends", body("code", it)); asked = true }
            people.me?.code?.let { code ->
                Column {
                    Words("your code", 22)
                    SelectionContainer { BigLines(listOf(code), 80, f.width - 52.u) }
                    Flow { PageWord("send it", 24) { model.shareText("${people.address}/add/$code") }; Act("new code") { people.account.change(buildJsonObject { put("newCode", true) }) } }
                }
            }
        }
    }
}

@Composable
fun NewGroupScreen(model: Model) {
    val start = remember { model.takeCode() }
    var joins by remember { mutableStateOf(start.isNotEmpty()) }
    BigPage("group") {
        Margin(30) {
            Flow(38, modifier = Modifier.padding(start = 14.u)) { Pick("new", !joins, 0) { joins = false }; Pick("join", joins, 1) { joins = true } }
            key(joins) {
                Entry(if (joins) "group code" else "group name", if (joins) "join" else "make", if (joins) start else "", width = 338) {
                    model.people.account.act("POST", if (joins) "/groups/join" else "/groups", body(if (joins) "code" else "name", it))
                    model.back()
                }
            }
        }
    }
}

@Composable
fun SomeoneScreen(model: Model, id: String) {
    val people = model.people; val account = people.account; val feed = people.feed
    val friend = feed.friends.any { it.id == id }
    val person = (feed.friends + feed.groups.flatMap { it.members }).firstOrNull { it.id == id }
    BigPage(person?.username ?: "gone") {
        Margin {
            if (person != null && id != people.me?.id) Flow {
                if (friend) {
                    var nudged by remember { mutableStateOf(false) }
                    Act(if (nudged) "nudged" else "nudge") { account.act("POST", "/nudges", body("to", id)); nudged = true }
                    Act("remove", "really remove") { account.act("DELETE", "/friends/$id"); model.back() }
                }
                Act("block", "really block") { account.act("POST", "/blocks", body("user", id)); model.back() }
                PageWord("report", 24) { model.go(Page.Report(id, null)) }
            }
        }
        Shares(model, feed.shares.filter { it.by.id == id }, byName = false)
    }
}

private enum class Editing { NAME, REMOVING, HANDING }

@Composable
fun GroupScreen(model: Model, id: String) {
    val people = model.people; val account = people.account; val feed = people.feed
    val group = feed.groups.firstOrNull { it.id == id }
    val mine = group != null && group.owner == people.me?.id
    var editing by remember { mutableStateOf<Editing?>(null) }
    Reload(model, 4000) // somebody may open a room meanwhile
    BigPage(group?.name ?: "gone") { f ->
        if (group == null) return@BigPage
        Margin {
            when (editing) {
                Editing.NAME -> Entry("group name", "rename", group.name, width = 338) { account.act("PATCH", "/groups/$id", body("name", it)); editing = null }
                Editing.REMOVING -> Big("remove who?", 56, 56)
                Editing.HANDING -> Big("give it to who?", 56, 56)
                null -> {}
            }
            val others = group.members.filter { it.id != people.me?.id }
            Flow(30, 4) {
                when (editing) {
                    Editing.REMOVING -> for (p in others) key(p.id) { Act(p.username, "remove ${p.username}") { account.act("DELETE", "/groups/$id/members/${p.id}"); editing = null } }
                    Editing.HANDING -> for (p in others) key(p.id) { Act(p.username, "give to ${p.username}") { account.act("PATCH", "/groups/$id", body("owner", p.id)); editing = null } }
                    else -> for (p in group.members) key(p.id) { PageWord(p.username, 24) { if (p.id != people.me?.id) model.go(Page.Someone(p.id)) } }
                }
            }
            if (editing == null) RoomLine(model, group, f)
            Column {
                Words("code", 22)
                SelectionContainer { Big(group.code, 56, 56) }
                PageWord("invite", 24) { model.shareText("${people.address}/join/${group.code}") }
            }
        }
        Shares(model, (feed.shares + feed.mine).filter { id in it.groups && it.ready }.sortedByDescending { it.startedAt })
        Margin {
            Flow {
                if (editing != null) PageWord("stop", 24) { editing = null }
                else if (mine) {
                    PageWord("rename", 24) { editing = Editing.NAME }
                    if (group.members.size > 1) { PageWord("remove", 24) { editing = Editing.REMOVING }; PageWord("hand over", 24) { editing = Editing.HANDING } }
                    Act("delete", "really delete") { account.act("DELETE", "/groups/$id"); model.back() }
                } else Act("leave", "really leave") { account.act("DELETE", "/groups/$id/members/${people.me?.id}"); model.back() }
            }
        }
    }
}

/** On a group's page: open a room, or join the one that is there. */
@Composable
private fun RoomLine(model: Model, group: Feed.Group, f: Frame) {
    val room = group.room
    val first = room?.people?.let { all -> all.firstOrNull { it.id != model.people.me?.id } ?: all.firstOrNull() }
    if (first == null) return Press("study together", { model.go(Page.Together(group.id)) }) { Big("study together", 56, 60) }
    Column {
        val more = room.people.size - 1
        BigLines(listOf(first.username + (if (more > 0) " + $more" else " is") + if (room.started) " working" else " waiting"), 56, f.width - 52.u)
        Words(room.words, 22)
        Spacer(Modifier.height(12.u))
        SolidWord("join") { model.sitDown(group.id) }
    }
}

/** Somebody's session, or one of mine that I shared. */
@Composable
fun SharedScreen(model: Model, id: String) = Whole { f ->
    val people = model.people; val account = people.account; val share = people.feed.share(id)
    if (share == null) return@Whole BigLines(listOf("gone"), 118, f.width - 48.u, Modifier.padding(start = 26.u, top = f.top))
    var playing by remember { mutableStateOf(false) }
    // Played from a file that is gone when the page closes. Nothing of theirs stays here unless saved.
    val video = remember(id) { model.shareFolder().resolve("video.mp4") }
    DisposableEffect(id) { onDispose { video.parentFile?.deleteRecursively() } }
    Box(Modifier.fillMaxWidth().height(f.height - 324.u - f.low).clipToBounds()) {
        if (playing) Press("stop", { playing = false }, Modifier.fillMaxSize()) { Player(video, { playing = false }, Modifier.fillMaxSize()) }
        else {
            Filled(remoteStill(people, id), Modifier.fillMaxSize(), Palette.night)
            var problem by remember { mutableStateOf<String?>(null) }; var loading by remember { mutableStateOf(false) }
            Press("play", {
                if (!loading) { loading = true; people.later {
                    problem = runCatching { if (!video.exists()) Server.fetch(account.links(id).video, video); playing = true }.exceptionOrNull()?.let { (it as? ServerError)?.message ?: "did not work" }
                    loading = false
                } }
            }, Modifier.align(Alignment.BottomStart).padding(start = 26.u, bottom = 20.u)) { Words(problem ?: if (loading) "wait" else "play", 24, color = Color.White) }
        }
    }
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(324.u + f.low).padding(bottom = 32.u + f.low)) {
        BigLines(listOf(share.by.username, listOfNotNull(Times.length(share.length), share.tag.ifEmpty { null }).joinToString(" of ")), 90, f.width - 48.u, Modifier.padding(start = 24.u, top = 24.u))
        Spacer(Modifier.weight(1f))
        Flow(24, 0, Modifier.padding(horizontal = 26.u)) {
            if (share.by.id == people.me?.id) {
                Words("${share.kudos} kudos", 24)
                Act("unshare", "really unshare") { share.session?.let(people.uploads::cancelSharing); account.act("DELETE", "/shares/$id"); model.back() }
            } else {
                Act("kudos", modifier = Modifier.padding(start = 12.u).penCircle(share.gaveKudos, PenSize.SMALL, 2), picked = share.gaveKudos) { account.act(if (share.gaveKudos) "DELETE" else "POST", "/shares/$id/kudos") }
                var word by remember { mutableStateOf("save video") }
                Act(word) { word = model.saveVideo(share) }
                PageWord("report", 24) { model.go(Page.Report(null, id)) }
            }
        }
    }
}

@Composable
fun ReportScreen(model: Model, user: String?, share: String?) = BigPage("report") {
    Margin(24) {
        Entry("what is wrong", "send", width = 338) {
            model.people.account.act("POST", "/reports", buildJsonObject { put("reason", it); user?.let { put("user", it) }; share?.let { put("share", it) } })
            model.back()
        }
        Words("a person reads it within a day", 20, wrap = true)
    }
}

@Composable
fun SettingsScreen(model: Model) {
    val people = model.people; val account = people.account; val me = people.me
    var renaming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!people.pretending) withContext(Dispatchers.IO) { runCatching { account.loadMe(); people.uploads.loadBackups() } } }
    BigPage(me?.username ?: "me") {
        Margin {
            if (me != null) {
                Words(me.email, 22, wrap = true)
                if (renaming) Entry("username", "rename", me.username, width = 338) { account.change(body("username", it)); renaming = false }
                YesNo("friends see when I work", me.showsWorking) { people.showWorking(it); if (it) model.tellWorking() }
                YesNo("nudges", !me.refusesNudges) { account.change(buildJsonObject { put("refusesNudges", !it) }) }
                Column {
                    YesNo("back up my lapses", people.backsUp) { people.uploads.setBackup(it); if (it) people.send() }
                    val waiting = people.jobs.count { it.backup }; val left = people.fetching; val problem = people.problem
                    if (problem != null) Words(problem, 22, line = 28, wrap = true) else if (people.backsUp && waiting > 0) Words("$waiting to go", 22)
                    val missing = people.saved?.let { model.sessions.filter { s -> s.id in it && !model.files.video(s.id).exists() } }.orEmpty()
                    if (left != null) Words("getting $left", 24) else if (missing.isNotEmpty()) Act("get ${missing.size} back") { people.uploads.bringBack(missing); missing.forEach { model.look(it.id) } }
                    if (people.saved?.isNotEmpty() == true) Act("delete backups", "really delete backups") { people.uploads.deleteBackups(); account.loadMe() }
                }
                if (me.usedBytes > 0) Words("${Math.ceil(me.usedBytes / 1e6).toInt()} of ${(me.totalBytes / 1e6).toInt()} mb used", 22)
                if (me.blocked.isNotEmpty()) Column {
                    Big("blocked", 38, 44)
                    for (p in me.blocked) key(p.id) { Act(p.username, "unblock ${p.username}") { account.act("DELETE", "/blocks/${p.id}"); account.loadMe() } }
                }
            }
            Flow {
                PageWord("rename", 24) { renaming = true }
                Act("export") { model.export() }
                PageWord("rules", 24) { model.web("rules") }
                PageWord("privacy", 24) { model.web("privacy") }
                Act("sign out", "really sign out") { account.signOut(); model.home() }
            }
            Column {
                Words(people.address?.let { runCatching { URI(it).host }.getOrNull() }.orEmpty(), 22, line = 30)
                Words("to use another server, sign out first", 18, line = 26, wrap = true)
            }
            // Deletes what is on the server. Sessions on the phone stay.
            Act("delete account", "delete the account, shares and backups") { account.deleteAccount(); model.home() }
        }
    }
}

@Composable
private fun YesNo(title: String, yes: Boolean, set: (Boolean) -> Unit) = Column(Modifier.semantics { contentDescription = title }) {
    Big(title, 38, 44)
    Flow(38, modifier = Modifier.padding(start = 14.u)) {
        Act("yes", modifier = Modifier.penCircle(yes, PenSize.SMALL, 0), picked = yes) { set(true) }
        Act("no", modifier = Modifier.penCircle(!yes, PenSize.SMALL, 1), picked = !yes) { set(false) }
    }
}

/** Who sees a session. Nobody, until somebody is picked here. */
@Composable
fun AudienceScreen(model: Model, session: Session) {
    val people = model.people; val feed = people.feed; val uploads = people.uploads
    val old = feed.mine.firstOrNull { it.session == session.id }; val job = people.jobs.firstOrNull { it.session == session.id && it.friends != null }
    var friends by remember { mutableStateOf((job?.friends ?: old?.friends).orEmpty().toSet()) }
    var groups by remember { mutableStateOf((job?.groups ?: old?.groups).orEmpty().toSet()) }
    BigPage("who sees it") {
        Column(Modifier.fillMaxWidth().padding(start = 40.u, end = 26.u), Arrangement.spacedBy(30.u)) {
            if (feed.friends.isEmpty() && feed.groups.isEmpty()) Words("nobody yet. add friends first", 22, line = 28, wrap = true)
            if (feed.friends.isNotEmpty()) Flow(34, 8) { feed.friends.forEachIndexed { i, p -> Pick(p.username, p.id in friends, i, 28) { friends = if (p.id in friends) friends - p.id else friends + p.id } } }
            if (feed.groups.isNotEmpty()) Flow(34, 8) { feed.groups.forEachIndexed { i, g -> Pick(g.name, g.id in groups, i + 1, 28) { groups = if (g.id in groups) groups - g.id else groups + g.id } } }
            Flow(24, 8) {
                if (friends.isNotEmpty() || groups.isNotEmpty()) SolidWord(if (old == null) "send" else "change") { uploads.share(session, model.tagName(session), friends.toList(), groups.toList()); people.send(); model.back() }
                if (old != null) Act("unshare", "really unshare") { uploads.cancelSharing(session.id); people.account.act("DELETE", "/shares/${old.id}"); model.back() }
            }
        }
    }
}

/** Nudges and kudos since last time, once. Any tap goes on. */
@Composable
fun NewsScreen(nudges: List<String>, kudos: List<String>, done: () -> Unit) = Whole { f ->
    Press("ok", done, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 26.u).padding(top = f.top + 30.u), Arrangement.spacedBy(20.u)) {
            // The nudge itself: the wordmark with its question marks.
            if (nudges.isNotEmpty()) { Wordmark(Modifier.size(335.u, 92.u)); for (name in nudges.take(5)) BigLines(listOf(name), 80, f.width - 52.u) }
            if (kudos.isNotEmpty()) { Big("kudos", 118, 100, Modifier.padding(top = 20.u)); for (name in kudos.take(5)) BigLines(listOf(name), 56, f.width - 52.u) }
        }
    }
}

// studying together

/** What it will be: the same choice as on the start screen. Also to change it while waiting. */
@Composable
fun TogetherScreen(model: Model, group: String) = BigPage("together") {
    val waiting = model.people.room != null
    Column(Modifier.padding(start = 28.u, end = 20.u, top = 20.u), Arrangement.spacedBy(34.u)) {
        Modes(model.choice, choose = model::choose)
        SolidWord(if (waiting) "change" else "open") { if (waiting) { model.people.together.change(model.choice.plan); model.back() } else model.sitDown(group) }
    }
}

/** Who is there, and the red circle. Anybody can start. */
@Composable
fun WaitingScreen(model: Model, group: String) = Whole { f ->
    val people = model.people; val room = people.room
    var problem by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(top = f.top + 100.u, bottom = 320.u).verticalScroll(rememberScrollState()).padding(horizontal = 26.u), Arrangement.spacedBy(6.u)) {
        for (p in room?.people.orEmpty()) key(p.id) {
            // My own is known right away, the others' from the server.
            val says = if (p.id == people.me?.id) (if (people.voiceOn) (if (people.muted) "muted" else "voice") else null) else room?.voice?.get(p.id)?.let { if (it == "muted") "muted" else "voice" }
            Row(horizontalArrangement = Arrangement.spacedBy(12.u), verticalAlignment = Alignment.CenterVertically) {
                BigLines(listOf(p.username), 80, f.width - (if (says == null) 52 else 140).u)
                if (says != null) Words(says, 22, Modifier.offset(y = 13.u))
            }
        }
        problem?.let { Words(it, 22, line = 28, wrap = true) }
    }
    Box(Modifier.align(Alignment.BottomStart).padding(start = 26.u, end = 26.u, bottom = 278.u)) { VoiceWords(people, group, size = 24) }
    Row(Modifier.fillMaxWidth().background(Palette.paper).padding(top = f.top, start = 26.u, end = 26.u, bottom = 8.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // Tapping it changes it, like the numbers on the start screen.
        Press("${room?.words}, change it", { model.go(Page.Together(group)) }) { BigLines(listOf(room?.words.orEmpty()), 80, 262.u) }
        Link("leave", go = model::leaveRoom)
    }
    StartCircle { people.later { problem = runCatching { people.together.start() }.exceptionOrNull()?.let { (it as? ServerError)?.message ?: "did not work" } } }
}

/** The seconds until everybody starts. Minutes, for somebody waiting for the next block of a pomodoro. */
@Composable
fun CountdownScreen(model: Model) = Whole(Color.Black) { f ->
    val people = model.people; val at = people.startsAt
    fun left() = maxOf(1, ((at ?: 0) - System.currentTimeMillis() + 999) / 1000)
    val seconds by produceState(left(), at) { while (true) { value = left(); delay(50) } }
    val text = if (seconds < 100) "$seconds" else "${(seconds + 59) / 60}m"
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.72f), Alignment.Center) { val s = if (text.length > 1) (if (text.length > 2) 230 else 300) else 452; Big(text, s, s, Modifier.semantics { contentDescription = "starts in $text" }, Palette.chalk, -0.02) }
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 26.u).padding(bottom = 40.u + f.low), Arrangement.spacedBy(16.u), Alignment.Bottom) {
        Box(Modifier.weight(1f)) { BigLines(people.room?.people.orEmpty().map { it.username }.chunked(3).take(2).map { it.joinToString("  ") }, 44, f.width - 150.u, color = Palette.chalk) }
        Press("leave", model::leaveRoom) { Big("leave", 44, 44, color = Palette.chalk) }
    }
}
