package proveit

import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Signing in, syncing, and everything between people. The rest of the app works
 * without it and never waits for it. Its functions wait for the server, so call
 * them away from the thread that draws the screen.
 */
class Account(private val store: Store, private val secrets: Secrets, private val standard: String? = null, private val now: () -> Long = System::currentTimeMillis) {
    /** Where the sign-in is kept: something that other people on the computer cannot read. */
    interface Secrets { fun read(): String?; fun write(text: String?) }

    @Serializable private data class Saved(val address: String, val token: String, val id: String)

    @Volatile private var saved = secrets.read()?.let { runCatching { json.decodeFromString(Saved.serializer(), it) }.getOrNull() }
    // Shown right away, also without a connection.
    @Volatile var me: Me? = if (saved == null) null else load("me", Me.serializer()); private set
    @Volatile var feed: Feed = (if (saved == null) null else load("feed", Feed.serializer())) ?: Feed(); private set
    /** When [feed] arrived, to keep friends' clocks running on screen. */
    @Volatile var feedTime = now(); private set

    val isSignedIn get() = saved != null
    /** My user id. */
    val id get() = saved?.id
    /** Called when anything above has changed. */
    var changed: () -> Unit = {}
    /** Called when syncing may have changed sessions or tags. */
    var synced: () -> Unit = {}
    /** Called after signing out, in whatever way. */
    var signedOut: () -> Unit = {}

    private fun <T> load(key: String, type: kotlinx.serialization.KSerializer<T>): T? = store.note(key)?.let { runCatching { json.decodeFromString(type, it) }.getOrNull() }

    // the server

    /** null if none has been entered and the app came without one. */
    val address: String? get() = saved?.address ?: store.note("server") ?: standard

    /** Empty goes back to the standard one. */
    fun setAddress(text: String): Boolean {
        val url = if (text.isEmpty()) null else Server.address(text) ?: return false
        store.setNote("server", url)
        changed()
        return true
    }

    /** Runs a request as the signed-in person. If the server says we are signed out, believe it. */
    fun <T> ask(work: (Server) -> T): T {
        val s = saved ?: throw ServerError(401, "sign in")
        try { return work(Server(s.address, s.token)) } catch (e: ServerError) {
            if (e.isSignedOut && saved == s) forget()
            throw e
        }
    }

    // signing in and out

    fun requestCode(email: String): String = Server(address ?: throw ServerError(0, "no server")).requestCode(email)

    fun signIn(request: String, code: String) {
        val address = address ?: return
        val got = Server(address).signIn(request, code)
        remember(Saved(address, got.token, got.record.id))
        loadMe()
        sync()
    }

    private fun remember(new: Saved?) {
        saved = new
        secrets.write(new?.let { json.encodeToString(Saved.serializer(), it) })
    }

    /** Everything on this device stays. */
    fun signOut() {
        runCatching { ask { it.send("DELETE", "/api/proveit/presence") } }
        forget()
    }

    private fun forget() {
        remember(null)
        me = null
        feed = Feed()
        stills.clear()
        for (key in listOf("me", "feed")) store.setNote(key, null)
        signedOut()
        changed()
    }

    fun deleteAccount() {
        ask { it.send("DELETE", "/api/proveit/me") }
        forget()
    }

    /** Everything the server has about me. */
    fun export(to: File) = to.writeText(ask { it.send("GET", "/api/proveit/export") })

    // syncing

    /** When the app opens and after every change. Failing is normal: next time. */
    @Synchronized fun sync() {
        val s = saved ?: return
        try {
            ask { Syncer(store, ServerRemote(it, s.id), s.address + "/" + s.id).sync(now()) }
            synced()
            // Keep the sign-in fresh. It lasts 90 days without use.
            val day = LocalDate.now().toString()
            if (store.note("refreshed") != day) {
                val new = ask { it.refresh() }
                if (saved == s) remember(s.copy(token = new.token))
                store.setNote("refreshed", day)
            }
        } catch (_: ServerError) {}
    }

    fun loadMe() {
        val text = ask { it.send("GET", "/api/proveit/me") }
        me = Server.read<Me>(text)
        store.setNote("me", text)
        changed()
    }

    fun loadFeed() {
        val text = ask { it.send("GET", "/api/proveit/feed") }
        val new = Server.read<Feed>(text)
        feedTime = now()
        if (new != feed) { feed = new; store.setNote("feed", text) }
        changed()
    }

    /** One request, then everything on screen is up to date. */
    fun act(method: String, path: String, body: JsonObject? = null) {
        ask { it.send(method, "/api/proveit$path", body) }
        loadFeed()
    }

    fun change(body: JsonObject) {
        ask { it.send("POST", "/api/proveit/me", body) }
        loadMe()
    }

    // what others shared

    fun links(share: String): Links = ask { it.ask("GET", "/api/proveit/shares/$share/links") }

    private val stills = ConcurrentHashMap<String, ByteArray>()
    /** Kept in memory only. Nothing of a friend's is saved here. */
    fun still(share: String): ByteArray? = stills[share] ?: runCatching { Server.fetch(links(share).still) }.getOrNull()?.also { stills[share] = it }

    // who is working

    /** At the start, at pauses and at the end (null). Never waited for. */
    fun report(session: Session?, tag: String?) {
        if (me?.showsWorking != true) return
        val t = now()
        runCatching {
            if (session == null) return@runCatching ask { it.send("DELETE", "/api/proveit/presence") }
            ask {
                it.send("PUT", "/api/proveit/presence", buildJsonObject {
                    put("running", Math.round(session.running(t))); put("paused", session.isPaused); put("tag", tag.orEmpty())
                    session.timerEnd?.let { end -> put("left", maxOf(1, (end - t) / 1000)) }
                })
            }
        }
    }

    /** For pictures and tests, without a server. */
    fun pretend(me: Me, feed: Feed, stills: Map<String, ByteArray> = emptyMap()) {
        saved = Saved("https://example.com", "", me.id)
        this.me = me; this.feed = feed; this.stills.putAll(stills)
        changed()
    }
}
