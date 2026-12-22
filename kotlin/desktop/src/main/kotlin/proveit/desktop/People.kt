package proveit.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.file.Files as Disk
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Executors
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import proveit.*

/** The sign-in, in a file that only this user can read. */
private class SecretFile(private val file: File) : Account.Secrets {
    override fun read() = runCatching { file.readText() }.getOrNull()
    override fun write(text: String?) {
        file.delete()
        if (text == null) return
        // Closed to others from the start, and not only after the text is in it.
        runCatching { Disk.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }.onFailure { file.createNewFile() } // Windows has no such permissions
        file.writeText(text)
    }
}

/** What the shared code knows about people, for the screens: they redraw when it changes. */
class People(private val store: Store, files: Files, now: () -> Long, private val sessions: () -> List<Session>) {
    private val workers = Executors.newCachedThreadPool { Thread(it, "network").apply { isDaemon = true } }
    /** Runs something that talks to the server, without waiting for it. */
    fun later(work: () -> Unit) { workers.execute { runCatching(work).onFailure { if (it !is ServerError) System.err.println("network: $it") } } }

    val account = Account(store, SecretFile(files.root.resolve("account")), STANDARD, now)
    val uploads = Uploads(store, account, object : Uploads.Footage { override fun video(session: String) = files.video(session); override fun still(session: String) = files.still(session) })
    val together = Together(account, now, ::later)
    val voice = Voice(account, Microphone(), now, ::later)

    // The shared code knows nothing of Compose. Reading `version` ties a screen to it.
    private var version by mutableStateOf(0)
    private fun <T> seen(value: T): T { version; return value }
    @Synchronized private fun bump() { version++ }

    val me get() = seen(account.me)
    val feed get() = seen(account.feed)
    val feedTime get() = seen(account.feedTime)
    val signedIn get() = seen(account.isSignedIn)
    val address get() = seen(account.address)
    val jobs get() = seen(uploads.jobs)
    val backsUp get() = seen(uploads.backsUp)
    val saved get() = seen(uploads.saved)
    val problem get() = seen(uploads.problem)
    val fetching get() = seen(uploads.fetching)
    val room get() = seen(together.room)
    val group get() = seen(together.group)
    val voiceOn get() = seen(voice.isOn)
    val muted get() = seen(voice.isMuted)
    val hears get() = seen(voice.hears)
    val voiceProblem get() = seen(voice.problem)
    val startsAt get() = seen(together.startsAt)

    /** New nudges and kudos, to show once. */
    var news by mutableStateOf<Pair<List<String>, List<String>>?>(null)

    init {
        account.changed = ::bump; uploads.changed = ::bump; together.changed = { if (together.group == null) voice.hangUp(tell = false); bump() }; voice.changed = ::bump
        account.signedOut = { uploads.cancelAll(); together.leave() }
    }

    private var last = 0L
    /** When the app opens, and when somebody comes back to it. */
    fun refresh(home: () -> Boolean) {
        if (!account.isSignedIn || System.currentTimeMillis() - last < 20_000) return
        last = System.currentTimeMillis()
        later {
            account.sync()
            account.loadMe() // it may have been changed on the phone
            uploads.run(sessions)
            account.loadFeed()
            val f = account.feed
            // Not over a running session: that is what the nudge was about.
            if (news != null || !home() || f.nudges.isEmpty() && f.kudos.isEmpty()) return@later
            news = f.nudges.map { it.from.username }.distinct() to f.kudos.map { it.from.username }.distinct()
            account.act("POST", "/seen", buildJsonObject { putJsonArray("ids") { (f.nudges.map { it.id } + f.kudos.map { it.id }).forEach { add(it) } } })
        }
    }

    fun send() = later { uploads.run(sessions) }
    fun syncSoon() { if (account.isSignedIn) later { account.sync() } }

    /** Asked when the first friend is there, and never again after an answer. */
    val asksAboutWorking get() = seen(store.note("answeredWorking") != "yes" && account.me?.showsWorking == false)
    fun showWorking(on: Boolean) {
        account.change(buildJsonObject { put("showsWorking", on) })
        store.setNote("answeredWorking", "yes")
        bump()
    }

    fun open(page: String) { account.address?.let { runCatching { ProcessBuilder("xdg-open", "$it/$page").start() } } }

    /** The pictures of the tests have no server behind them. */
    var pretending = false; private set
    fun pretend(me: Me, feed: Feed, stills: Map<String, ByteArray>) { pretending = true; account.pretend(me, feed, stills) }

    companion object { private const val STANDARD = "https://proveit.edwrdq.com" }
}
