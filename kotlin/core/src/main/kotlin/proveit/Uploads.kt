package proveit

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Sends shared and backed up sessions to storage, one at a time. What is left to
 * do is saved, so a restart goes on where it was.
 */
class Uploads(private val store: Store, private val account: Account, private val files: Footage) {
    interface Footage { fun video(session: String): File; fun still(session: String): File }

    /** [friends] and [groups] are null for something that is only a backup. */
    @Serializable
    data class Job(
        val session: String, val length: Double, val startedAt: Long, val day: String, val tag: String = "",
        val friends: List<String>? = null, val groups: List<String>? = null, val backup: Boolean = false, val error: String? = null,
    )

    @Volatile var jobs: List<Job> = store.note("uploads")?.let { runCatching { json.decodeFromString(ListSerializer(Job.serializer()), it) }.getOrNull() }.orEmpty(); private set
    /** Off until the person turns it on, on each device and for each account. */
    @Volatile var backsUp = store.note("backup") == "yes"; private set
    /** What the server has: the id there for each session. null until it has said so. */
    @Volatile var saved: Map<String, String>? = null; private set
    /** Why backing up has stopped, such as "your space is full". */
    @Volatile var problem: String? = null; private set
    /** How many are still to be fetched, while that goes on. */
    @Volatile var fetching: Int? = null; private set
    var changed: () -> Unit = {}
    private val refused = mutableSetOf<String>()

    fun job(session: String) = jobs.firstOrNull { it.session == session }

    @Synchronized private fun edit(change: (List<Job>) -> List<Job>) {
        jobs = change(jobs)
        store.setNote("uploads", json.encodeToString(ListSerializer(Job.serializer()), jobs))
        changed()
    }

    /** Adds a job, or changes the one there is. */
    private fun want(s: Session, change: (Job) -> Job) = edit { all ->
        val old = all.firstOrNull { it.session == s.id } ?: Job(s.id, s.length, s.startedAt, s.day)
        all.filter { it.session != s.id } + change(old).copy(error = null)
    }

    /** Call [run] after it. */
    fun share(s: Session, tag: String?, friends: List<String>, groups: List<String>) = want(s) { it.copy(friends = friends, groups = groups, tag = tag.orEmpty()) }

    /** For a session that is deleted. */
    fun cancel(session: String) = edit { all -> all.filter { it.session != session } }

    /** Unsharing. The backup, if there is one, goes on. */
    fun cancelSharing(session: String) = edit { all -> all.mapNotNull { if (it.session != session) it else if (it.backup) it.copy(friends = null, groups = null) else null } }

    /** What was waiting belongs to the account that is gone now. The next one decides about backup for itself. */
    fun cancelAll() {
        backsUp = false; saved = null; problem = null
        synchronized(refused) { refused.clear() }
        store.setNote("backup", null)
        edit { emptyList() }
    }

    // sending

    private val running = AtomicBoolean(); private val again = AtomicBoolean()

    /** Sends everything that waits. A second call while one is at it only makes that one look again. */
    fun run(sessions: () -> List<Session> = { emptyList() }) {
        again.set(true)
        while (again.get() && running.compareAndSet(false, true)) {
            try { while (again.getAndSet(false)) if (account.isSignedIn && sendAll()) backUp(sessions()) } finally { running.set(false) }
        }
    }

    /** False without a connection. */
    private fun sendAll(): Boolean {
        for (job in jobs) if (job.error == null && !send(job.session)) return false
        return true
    }

    @Serializable private data class Slot(val url: String, val headers: Map<String, String>)
    @Serializable private data class Answer(val id: String, val ready: Boolean, val video: Slot? = null, val still: Slot? = null)

    /** Until it is done, or cannot be done. The wishes can change while files are on their way: then it goes around again. */
    private fun send(session: String): Boolean {
        while (true) {
            val job = job(session) ?: return true
            try {
                val video = files.video(session); val still = files.still(session)
                if (!video.exists() || !still.exists()) throw ServerError(400, "there is no video")
                val answer: Answer = account.ask {
                    it.ask("POST", "/api/proveit/shares", buildJsonObject {
                        put("session", session); put("length", job.length); put("startedAt", job.startedAt); put("day", job.day)
                        put("videoBytes", video.length()); put("stillBytes", still.length())
                        if (job.friends != null && job.groups != null) {
                            put("friends", buildJsonArray { job.friends.forEach { add(JsonPrimitive(it)) } })
                            put("groups", buildJsonArray { job.groups.forEach { add(JsonPrimitive(it)) } })
                            put("tag", job.tag)
                        }
                        if (job.backup) put("backup", true)
                    })
                }
                if (job(session) == null) return true // cancelled
                if (!answer.ready) {
                    for ((slot, file) in listOf(answer.video to video, answer.still to still)) if (slot != null) Server.put(slot.url, slot.headers, file)
                    if (job(session) == null) return true
                    account.ask { it.send("POST", "/api/proveit/shares/${answer.id}/ready") }
                }
                if (job(session) != job) continue
                if (job.backup) saved = saved.orEmpty() + (session to answer.id)
                cancel(session)
                runCatching { account.loadFeed() }
                return true
            } catch (e: ServerError) {
                // No connection is not an error, only later. Anything else needs the person.
                if (e.isOffline || e.isSignedOut) return false
                failed(job, e)
                return true
            }
        }
    }

    /** `who sees it` shows what went wrong there. A backup has no page, so a full server shows in settings, and one bad video is left out until the next launch. */
    private fun failed(job: Job, e: ServerError) {
        if (job.backup) { if (e.status == 507) problem = e.message else synchronized(refused) { refused += job.session } }
        edit { all -> all.mapNotNull { if (it.session != job.session) it else if (it.friends == null) null else it.copy(error = e.message) } }
    }

    // backup

    @Serializable private data class Backups(val saved: List<Row>, val refused: List<String>) { @Serializable data class Row(val id: String, val session: String) }
    @Serializable private data class Left(val left: Int)

    fun loadBackups() {
        val got: Backups = account.ask { it.ask("GET", "/api/proveit/backups") }
        saved = got.saved.associate { it.session to it.id }
        synchronized(refused) { refused += got.refused }
        changed()
    }

    /** Call [run] after turning it on. What the server has stays there until it is deleted on purpose. */
    fun setBackup(on: Boolean) {
        backsUp = on; problem = null
        store.setNote("backup", if (on) "yes" else null)
        if (on) changed() else edit { all -> all.filter { !(it.backup && it.friends == null) }.map { it.copy(backup = false) } }
    }

    /** Every video that is not there yet, the newest first. */
    private fun backUp(sessions: List<Session>) {
        if (!backsUp) return
        problem = null
        try { loadBackups() } catch (_: ServerError) { return }
        for (s in sessions.sortedByDescending { it.startedAt }) {
            if (!backsUp) return
            if (saved?.containsKey(s.id) == true || synchronized(refused) { s.id in refused } || !files.video(s.id).exists()) continue
            want(s) { it.copy(backup = true) }
            // Full or offline: the others would fare no better now.
            if (!send(s.id) || problem != null) return
        }
    }

    /** Sessions whose video is on the server but not here. */
    fun missing(sessions: List<Session>) = sessions.filter { saved?.containsKey(it.id) == true && !files.video(it.id).exists() }

    /** Fetches those. If it is cut short, asking again fetches the rest. */
    fun bringBack(sessions: List<Session>) {
        if (fetching != null) return
        try {
            sessions.forEachIndexed { i, s ->
                val id = saved?.get(s.id) ?: return@forEachIndexed
                fetching = sessions.size - i
                changed()
                val links = account.links(id)
                // The still first: a video that is there counts as done.
                for ((link, place) in listOf(links.still to files.still(s.id), links.video to files.video(s.id))) {
                    if (store.session(s.id) == null) break // deleted here in the meantime
                    Server.fetch(link, place)
                }
            }
        } finally { fetching = null; changed() }
    }

    /** Turns backup off as well, or everything would be sent again. */
    fun deleteBackups() {
        setBackup(false)
        while (account.ask { it.ask<Left>("DELETE", "/api/proveit/backups") }.left > 0) { /* 50 at a time */ }
        loadBackups()
    }
}
