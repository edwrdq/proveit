package proveit.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import java.io.File
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import proveit.Server
import proveit.ServerError
import proveit.Session
import proveit.Words as Times
import proveit.desktop.Model.Page as P

/** Asks the server again while a page is open. */
@Composable
private fun Reload(people: People, every: Long) = LaunchedEffect(Unit) {
    while (!people.pretending) { withContext(Dispatchers.IO) { runCatching { people.account.loadFeed() } }; delay(every) }
}

/** Signing in, then a name, then friends: one after the other in one place. */
@Composable
fun FriendsScreen(model: Model) {
    val people = model.people; val me = people.me
    if (!people.signedIn) SignIn(model)
    else if (me != null && me.username.isEmpty()) PeoplePage("your name", model::back) {
        Entry("username", "take it") { people.account.change(buildJsonObject { put("username", it) }) }
        Words("by taking it you accept the rules: be kind, film only yourself, nothing indecent", 22)
        PageWord("rules") { people.open("rules") }
    } else Friends(model)
}

@Composable
private fun SignIn(model: Model) {
    val people = model.people; val account = people.account
    var asked by remember { mutableStateOf<Pair<String, String>?>(null) } // email, request
    var typingServer by remember { mutableStateOf(false) }
    val sent = asked
    if (typingServer || people.address == null) PeoplePage("server", { if (typingServer) typingServer = false else model.back() }) {
        Entry("server address", "use", people.address.orEmpty()) { if (!account.setAddress(it)) throw ServerError(0, "not an address"); typingServer = false }
        Words("friends and groups only work between people on the same server", 22)
    } else if (sent != null) PeoplePage("code", model::back) {
        Words("sent to ${sent.first}", 22)
        Entry("code", "sign in", digits = true) { account.signIn(sent.second, it); model.people.refresh { false } }
        PageWord("another email") { asked = null }
    } else PeoplePage("sign in", model::back) {
        Entry("email", "send code") { asked = it to account.requestCode(it) }
        Flow { PageWord("rules") { people.open("rules") }; PageWord("privacy") { people.open("privacy") }; PageWord("server") { typingServer = true } }
    }
}

@Composable
private fun Friends(model: Model) {
    val people = model.people; val account = people.account; val feed = people.feed
    Reload(people, 30_000)
    PeoplePage("friends", model::back, right = { Shares(model, feed.shares) }, foot = { PageWord("me") { model.go(P.Settings) } }) {
        if (feed.friends.isNotEmpty() && people.asksAboutWorking) Column {
            Big("show friends when you work?", 56, 60)
            Flow { ActionWord("yes") { people.showWorking(true) }; ActionWord("no") { people.showWorking(false) } }
        }
        for (p in feed.asking) key(p.id) {
            Row(horizontalArrangement = Arrangement.spacedBy(30.u), verticalAlignment = Alignment.CenterVertically) {
                Big(p.username, 56, 56)
                ActionWord("add") { account.act("POST", "/friends/${p.id}/accept") }
                ActionWord("no") { account.act("DELETE", "/friends/${p.id}") }
                ActionWord("block", "really block") { account.act("POST", "/blocks", buildJsonObject { put("user", p.id) }) }
            }
        }
        if (feed.working.isNotEmpty()) {
            val now by produceState(System.currentTimeMillis()) { while (true) { delay(5000); value = System.currentTimeMillis() } }
            Column(verticalArrangement = Arrangement.spacedBy(8.u)) {
                for (w in feed.working) key(w.by.id) {
                    val t = w.running + if (w.paused) 0.0 else maxOf(0L, now - people.feedTime) / 1000.0
                    Press("${w.by.username}, ${w.tag}, ${Times.length(t)}, ${if (w.paused) "paused" else "working now"}", { model.go(P.Someone(w.by.id)) }) {
                        Row(Modifier.height(72.u), Arrangement.spacedBy(8.u), Alignment.CenterVertically) {
                            Big("${t.toInt() / 3600}", 80, 72); RecordingDot(!w.paused, Modifier.size(18.u)); Big("%02d".format(t.toInt() / 60 % 60), 80, 72)
                            Big(w.by.username + if (w.tag.isEmpty()) "" else ", ${w.tag}", 44, 50, Modifier.padding(start = 16.u))
                        }
                    }
                }
            }
        }
        Flow { for (p in feed.friends) key(p.id) { PageWord(p.username) { model.go(P.Someone(p.id)) } }; PageWord("add", underline = true) { model.go(P.AddFriend) } }
        Column {
            Big("groups", 56, 60)
            Flow { for (g in feed.groups) key(g.id) { PageWord(g.name) { model.go(P.Group(g.id)) } }; PageWord("new", underline = true) { model.go(P.NewGroup) } }
        }
    }
}

@Composable
fun AddFriendScreen(model: Model) {
    val people = model.people
    var asked by remember { mutableStateOf(false) }
    PeoplePage(if (asked) "asked" else "add", model::back) {
        Entry("your friend's code", "ask") { people.account.act("POST", "/friends", buildJsonObject { put("code", it) }); asked = true }
        people.me?.code?.let { code ->
            Column(Modifier.padding(top = 20.u)) {
                Words("your code", 22)
                Big(code, 108, 96)
                Flow { CopyWord(model, "copy it", "${people.address}/add/$code"); ActionWord("new code") { people.account.change(buildJsonObject { put("newCode", true) }) } }
            }
        }
    }
}

/** Linux has no share sheet, so links go to the clipboard. */
@Composable
private fun CopyWord(model: Model, word: String, text: String) { var done by remember(text) { mutableStateOf(false) }; PageWord(if (done) "copied" else word) { model.copy(text); done = true } }

@Composable
fun NewGroupScreen(model: Model) {
    var joins by remember { mutableStateOf(false) }
    PeoplePage("group", model::back) {
        Flow { Choice("new", !joins, 0) { joins = false }; Choice("join", joins, 1) { joins = true } }
        key(joins) {
            Entry(if (joins) "group code" else "group name", if (joins) "join" else "make") {
                model.people.account.act("POST", if (joins) "/groups/join" else "/groups", buildJsonObject { put(if (joins) "code" else "name", it) })
                model.back()
            }
        }
    }
}

@Composable
private fun Choice(word: String, on: Boolean, shape: Int, pick: () -> Unit) = Press(word, pick, Modifier.penCircle(on, PenSize.SMALL, shape), on) { Words(word, 26) }

@Composable
fun SomeoneScreen(model: Model, id: String) {
    val people = model.people; val account = people.account; val feed = people.feed
    val friend = feed.friends.any { it.id == id }
    val person = (feed.friends + feed.groups.flatMap { it.members }).firstOrNull { it.id == id }
    PeoplePage(person?.username ?: "gone", model::back, right = { Shares(model, feed.shares.filter { it.by.id == id }, byName = false) }) {
        if (person != null && id != people.me?.id) Flow {
            if (friend) {
                var nudged by remember { mutableStateOf(false) }
                ActionWord(if (nudged) "nudged" else "nudge") { account.act("POST", "/nudges", buildJsonObject { put("to", id) }); nudged = true }
                ActionWord("remove", "really remove") { account.act("DELETE", "/friends/$id"); model.back() }
            }
            ActionWord("block", "really block") { account.act("POST", "/blocks", buildJsonObject { put("user", id) }); model.back() }
            PageWord("report") { model.go(P.Report(id, null)) }
        }
    }
}

private enum class Editing { NAME, REMOVING, HANDING }

@Composable
fun GroupScreen(model: Model, id: String) {
    val people = model.people; val account = people.account; val feed = people.feed
    val group = feed.groups.firstOrNull { it.id == id }
    val mine = group != null && group.owner == people.me?.id
    var editing by remember { mutableStateOf<Editing?>(null) }
    Reload(people, 4000) // somebody may open a room meanwhile
    PeoplePage(group?.name ?: "gone", model::back,
        right = { Shares(model, (feed.shares + feed.mine).filter { id in it.groups && it.ready }.sortedByDescending { it.startedAt }) },
        foot = {
            if (group != null) Flow {
                if (editing != null) PageWord("stop") { editing = null }
                else if (mine) {
                    PageWord("rename") { editing = Editing.NAME }
                    if (group.members.size > 1) { PageWord("remove") { editing = Editing.REMOVING }; PageWord("hand over") { editing = Editing.HANDING } }
                    ActionWord("delete", "really delete") { account.act("DELETE", "/groups/$id"); model.back() }
                } else ActionWord("leave", "really leave") { account.act("DELETE", "/groups/$id/members/${people.me?.id}"); model.back() }
            }
        }) {
        if (group == null) return@PeoplePage
        when (editing) {
            Editing.NAME -> Entry("group name", "rename", group.name) { account.act("PATCH", "/groups/$id", buildJsonObject { put("name", it) }); editing = null }
            Editing.REMOVING -> Big("remove who?", 56, 56)
            Editing.HANDING -> Big("give it to who?", 56, 56)
            null -> {}
        }
        val others = group.members.filter { it.id != people.me?.id }
        Flow {
            when (editing) {
                Editing.REMOVING -> for (p in others) key(p.id) { ActionWord(p.username, "remove ${p.username}") { account.act("DELETE", "/groups/$id/members/${p.id}"); editing = null } }
                Editing.HANDING -> for (p in others) key(p.id) { ActionWord(p.username, "give to ${p.username}") { account.act("PATCH", "/groups/$id", buildJsonObject { put("owner", p.id) }); editing = null } }
                else -> for (p in group.members) key(p.id) { PageWord(p.username) { if (p.id != people.me?.id) model.go(P.Someone(p.id)) } }
            }
        }
        if (editing != null) return@PeoplePage
        val room = group.room
        val first = room?.people?.let { all -> all.firstOrNull { it.id != people.me?.id } ?: all.firstOrNull() }
        if (first != null) Column {
            val more = room.people.size - 1
            val who = first.username + if (more > 0) " + $more" else " is"
            Big("$who ${if (room.started) "working" else "waiting"}", 80, 80)
            Words(room.words, 22)
            Spacer(Modifier.height(10.u))
            SolidWord("join") { model.join(id) }
        } else PageBig("study together") { model.go(P.Together(id)) }
        Column {
            Words("code", 22)
            Big(group.code, 56, 54)
            CopyWord(model, "copy invite", "${people.address}/join/${group.code}")
        }
    }
}

@Composable private fun PageBig(word: String, go: () -> Unit) = Press(word, go) { Big(word, 80, 80) }

/** Somebody's session, or one of mine that I shared. */
@Composable
fun SharedScreen(model: Model, id: String) = BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper).clipToBounds()) {
    val people = model.people; val account = people.account; val share = people.feed.share(id)
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        var playing by remember { mutableStateOf(false) }
        // Played from a file that is gone when the page closes. Nothing of theirs stays here unless saved.
        val video = remember(id) { File.createTempFile("proveit", ".mp4").apply { delete(); deleteOnExit() } }
        DisposableEffect(id) { onDispose { video.delete() } }
        if (share != null) Footage(remoteStill(people, id), video, playing, { playing = false }, Modifier.fillMaxSize().padding(top = 40.u, bottom = 240.u))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(208.u).padding(start = 54.u, end = 56.u)) {
            if (share == null) { Big("gone", 160, 140); Box(Modifier.align(Alignment.TopEnd)) { PageWord("back", go = model::back) }; return@Box }
            val words = listOfNotNull("${share.by.username} ${Times.length(share.length)}", share.tag.ifEmpty { null }).joinToString(" of ")
            Big(words, minOf(130f, 1040f / (words.length * 0.38f)), 110, spacing = -0.015)
            Box(Modifier.align(Alignment.BottomStart).padding(bottom = 32.u)) {
                Flow {
                    ActionWord(if (playing) "stop" else "play") { if (!playing && !video.exists()) Server.fetch(account.links(id).video, video); playing = !playing }
                    if (share.by.id == people.me?.id) {
                        Words("${share.kudos} kudos", 26)
                        ActionWord("unshare", "really unshare") { share.session?.let(people.uploads::cancelSharing); account.act("DELETE", "/shares/$id"); model.back() }
                    } else {
                        ActionWord("kudos", modifier = Modifier.penCircle(share.gaveKudos, PenSize.SMALL, 2), picked = share.gaveKudos) { account.act(if (share.gaveKudos) "DELETE" else "POST", "/shares/$id/kudos") }
                        var saved by remember { mutableStateOf(false) }
                        ActionWord(if (saved) "saved" else "save video") { model.saveVideo(share); saved = true }
                        PageWord("report") { model.go(P.Report(null, id)) }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 32.u)) { PageWord("back", underline = true, go = model::back) }
        }
    }
}

@Composable
fun ReportScreen(model: Model, user: String?, share: String?) = PeoplePage("report", model::back) {
    Entry("what is wrong", "send") {
        model.people.account.act("POST", "/reports", buildJsonObject { put("reason", it); user?.let { put("user", it) }; share?.let { put("share", it) } })
        model.back()
    }
    Words("a person reads it within a day", 22)
}

@Composable
fun SettingsScreen(model: Model) {
    val people = model.people; val account = people.account; val me = people.me
    var renaming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!people.pretending) withContext(Dispatchers.IO) { runCatching { account.loadMe(); people.uploads.loadBackups() } } }
    PeoplePage(me?.username ?: "me", model::back, foot = {
        Row(Modifier.width(1084.u), Arrangement.SpaceBetween) {
            Flow {
                PageWord("rename") { renaming = true }
                var saved by remember { mutableStateOf(false) }
                ActionWord(if (saved) "in downloads" else "export") { model.export(); saved = true }
                PageWord("rules") { people.open("rules") }
                PageWord("privacy") { people.open("privacy") }
                ActionWord("sign out", "really sign out") { account.signOut(); model.home() }
                // Deletes what is on the server. Sessions on this computer stay.
                ActionWord("delete account", "delete the account, shares and backups") { account.deleteAccount(); model.home() }
            }
            Words(people.address?.let { runCatching { URI(it).host }.getOrNull() }.orEmpty(), 22)
        }
    }) {
        if (me == null) return@PeoplePage
        Words(me.email, 22)
        if (renaming) Entry("username", "rename", me.username) { account.change(buildJsonObject { put("username", it) }); renaming = false }
        YesNo("friends see when I work", me.showsWorking) { people.showWorking(it) }
        YesNo("nudges", !me.refusesNudges) { account.change(buildJsonObject { put("refusesNudges", !it) }) }
        Column {
            YesNo("back up my lapses", people.backsUp) { people.uploads.setBackup(it); if (it) people.send() }
            val waiting = people.jobs.count { it.backup }; val left = people.fetching
            val problem = people.problem
            if (problem != null) Words(problem, 22) else if (people.backsUp && waiting > 0) Words("$waiting to go", 22)
            Flow {
                val missing = people.saved?.let { model.sessions.filter { s -> s.id in it && !model.files.video(s.id).exists() } }.orEmpty()
                if (left != null) Words("getting $left", 26) else if (missing.isNotEmpty()) ActionWord("get ${missing.size} back") { people.uploads.bringBack(missing); missing.forEach { model.look(it.id) } }
                if (people.saved?.isNotEmpty() == true) ActionWord("delete backups", "really delete backups") { people.uploads.deleteBackups(); account.loadMe() }
            }
        }
        if (me.usedBytes > 0) Words("${Math.ceil(me.usedBytes / 1e6).toInt()} of ${(me.totalBytes / 1e6).toInt()} mb used", 22)
        if (me.blocked.isNotEmpty()) Column {
            Big("blocked", 44, 48)
            Flow { for (p in me.blocked) key(p.id) { ActionWord(p.username, "unblock ${p.username}") { account.act("DELETE", "/blocks/${p.id}"); account.loadMe() } } }
        }
    }
}

@Composable
private fun YesNo(title: String, yes: Boolean, set: (Boolean) -> Unit) = Column {
    Big(title, 44, 48)
    Row(horizontalArrangement = Arrangement.spacedBy(38.u)) {
        ActionWord("yes", size = 24, modifier = Modifier.penCircle(yes, PenSize.SMALL, 0), picked = yes) { set(true) }
        ActionWord("no", size = 24, modifier = Modifier.penCircle(!yes, PenSize.SMALL, 1), picked = !yes) { set(false) }
    }
}

/** Who sees a session. Nobody, until somebody is picked here. */
@Composable
fun AudienceScreen(model: Model, session: Session) {
    val people = model.people; val feed = people.feed; val uploads = people.uploads
    val old = feed.mine.firstOrNull { it.session == session.id }; val job = people.jobs.firstOrNull { it.session == session.id && it.friends != null }
    var friends by remember { mutableStateOf((job?.friends ?: old?.friends).orEmpty().toSet()) }
    var groups by remember { mutableStateOf((job?.groups ?: old?.groups).orEmpty().toSet()) }
    PeoplePage("who sees it", model::back, right = {
        // What is sent is shown first: a screen may have something private on it.
        Column(Modifier.padding(top = 26.u)) {
            Footage(picture(model.files.still(session.id)), null, false, {}, Modifier.fillMaxWidth().height(330.u))
            Big(listOfNotNull(Times.length(session.length), model.tagName(session)).joinToString(" of "), 56, 64, Modifier.padding(top = 18.u))
        }
    }) {
        if (feed.friends.isEmpty() && feed.groups.isEmpty()) Words("nobody yet. add friends first", 22)
        if (feed.friends.isNotEmpty()) Column { Big("friends", 56, 60); Flow { feed.friends.forEachIndexed { i, p -> Choice(p.username, p.id in friends, i) { friends = if (p.id in friends) friends - p.id else friends + p.id } } } }
        if (feed.groups.isNotEmpty()) Column { Big("groups", 56, 60); Flow { feed.groups.forEachIndexed { i, g -> Choice(g.name, g.id in groups, i + 2) { groups = if (g.id in groups) groups - g.id else groups + g.id } } } }
        if (friends.isNotEmpty() || groups.isNotEmpty()) SolidWord(if (old == null) "send" else "change") { uploads.share(session, model.tagName(session), friends.toList(), groups.toList()); people.send(); model.back() }
        if (old != null) ActionWord("unshare", "really unshare") { uploads.cancelSharing(session.id); people.account.act("DELETE", "/shares/${old.id}"); model.back() }
        if (job != null) Words(job.error ?: "sending", 22)
    }
}

/** Nudges and kudos since last time, once. */
@Composable
fun NewsScreen(nudges: List<String>, kudos: List<String>, done: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper).clipToBounds()) {
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        Row(Modifier.padding(start = 58.u, top = 66.u), Arrangement.spacedBy(90.u)) {
            if (nudges.isNotEmpty()) Column { Wordmark(Modifier.size(438.u, 120.u)); for (name in nudges.take(6)) Big(name, 80, 84) }
            if (kudos.isNotEmpty()) Column { Big("kudos", 160, 124); for (name in kudos.take(6)) Big(name, 80, 84) }
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 58.u, bottom = 32.u)) { SolidWord("ok", act = done) }
    }
}

// studying together

/** What it will be: the same choice as on the start screen. Also to change it while waiting. */
@Composable
fun TogetherScreen(model: Model, group: String) {
    val waiting = model.people.room != null
    PeoplePage("together", model::back) {
        Column(verticalArrangement = Arrangement.spacedBy(18.u)) { Modes(model.choice, model::choose) }
        SolidWord(if (waiting) "change" else "open") { if (waiting) { model.people.together.change(model.choice.plan); model.back() } else model.join(group) }
    }
}

/** Who is there, and the red circle. Anybody can start. */
@Composable
fun WaitingScreen(model: Model, group: String) = BoxWithConstraints(Modifier.fillMaxSize().background(Palette.paper).clipToBounds()) {
    val people = model.people; val room = people.room
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        // Clicking the time changes it, like the numbers on the start screen.
        Press("${room?.words}, change it", { model.go(P.Together(group)) }, Modifier.offset(56.u, 46.u)) { Big(room?.words.orEmpty(), 118, 92) }
        Box(Modifier.align(Alignment.TopEnd).padding(top = 82.u, end = 58.u)) { PageWord("leave", 22, underline = true, go = model::leaveRoom) }
        val all = room?.people.orEmpty()
        val size = if (all.size > 4) 72 else 118 // many people get smaller names, in two columns
        Row(Modifier.padding(start = 58.u, top = 178.u), Arrangement.spacedBy(60.u)) {
            for (part in all.chunked(if (all.size > 4) 6 else 4)) Column { for (p in part) Row(horizontalArrangement = Arrangement.spacedBy(18.u)) {
                Big(p.username, size, size * 0.92)
                val says = if (p.id == people.me?.id) (if (people.voiceOn) (if (people.muted) "muted" else "voice") else null) else room?.voice?.get(p.id)?.let { if (it == "muted") "muted" else "voice" }
                if (says != null) Words(says, 22, Modifier.align(Alignment.Bottom).padding(bottom = (size * 0.1).u))
            } }
        }
        var problem by remember { mutableStateOf<String?>(null) }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 58.u, bottom = 32.u)) { problem?.let { Words(it, 22) }; VoiceWords(people, group) }
        Press("start", { people.later { problem = runCatching { people.together.start() }.exceptionOrNull()?.let { (it as? ServerError)?.message ?: "did not work" } } },
            Modifier.align(Alignment.BottomEnd).offset(90.u, 170.u).size(440.u).clip(CircleShape).background(Palette.red)) {
            Big("start", 132, 240, Modifier.align(Alignment.TopCenter).offset((-24).u), Color.White)
        }
    }
}

/** The seconds until everybody starts. Minutes, for somebody waiting for the next block of a pomodoro. */
@Composable
fun CountdownScreen(model: Model) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
    val people = model.people; val at = people.startsAt
    CompositionLocalProvider(LocalUnit provides minOf(maxWidth / 1200, maxHeight / 760)) {
        fun left() = maxOf(1, ((at ?: 0) - System.currentTimeMillis() + 999) / 1000)
        val seconds by produceState(left(), at) { while (true) { value = left(); delay(50) } }
        Big(if (seconds < 100) "$seconds" else "${(seconds + 59) / 60}m", 740, 560, Modifier.align(Alignment.TopCenter).padding(top = 62.u), Palette.chalk, -0.02)
        people.group?.let { Box(Modifier.align(Alignment.BottomStart).padding(start = 58.u, bottom = 108.u)) { VoiceWords(people, it, Palette.chalk) } }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 56.u, end = 56.u, bottom = 36.u).height(64.u), Arrangement.SpaceBetween) {
            Box(Modifier.weight(1f).clipToBounds()) { Big(people.room?.people.orEmpty().joinToString("  ") { it.username }, 64, 64, color = Palette.chalk) }
            Press("leave", model::leaveRoom) { Big("leave", 64, 64, color = Palette.chalk) }
        }
    }
}
