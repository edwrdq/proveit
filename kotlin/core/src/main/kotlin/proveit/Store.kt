package proveit

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Unknown fields come from newer versions, and are not an error. */
internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

/**
 * The device's copy of sessions and tags, in one SQLite file. It is the real
 * one: the app never waits for a server to read or write it.
 *
 * Each record is a row holding JSON and what syncing needs: when it changed,
 * whether it was deleted, and whether the server has it yet. Deleted records
 * stay as markers, so the deletion can reach other devices.
 */
class Store(driver: SQLiteDriver, path: String) : AutoCloseable {
    enum class Kind(val word: String) { SESSION("session"), TAG("tag") }

    data class Record(val kind: Kind, val id: String, val body: JsonObject, val changedAt: Long, val deleted: Boolean)

    private val db: SQLiteConnection = driver.open(path) // ":memory:" in tests
    private val lock = ReentrantLock()
    private var inTransaction = false

    init {
        // WAL survives the app being killed in the middle of a write.
        run("PRAGMA journal_mode = WAL")
        run(
            """CREATE TABLE IF NOT EXISTS records (
                kind TEXT NOT NULL, id TEXT NOT NULL, body TEXT NOT NULL, changed_at INTEGER NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0, unsynced INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (kind, id)) WITHOUT ROWID""",
        )
        run("CREATE TABLE IF NOT EXISTS notes (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID")
    }

    override fun close() = lock.withLock { db.close() }

    // Sessions. A record this version cannot read, made by a newer app, is left alone.

    fun sessions(): List<Session> = all(Kind.SESSION, Session.serializer()).sortedBy { it.startedAt }
    fun session(id: String): Session? = live(Kind.SESSION, id)?.let { json.decodeFromJsonElement(Session.serializer(), it) }
    fun save(session: Session, now: Long) = put(Kind.SESSION, session.id, Session.serializer(), session, now)
    fun deleteSession(id: String, now: Long) = markDeleted(Kind.SESSION, id, now)
    /** The IDs of sessions deleted here or on another device. */
    fun deletedSessions(): Set<String> = query("SELECT id FROM records WHERE kind = ? AND deleted = 1", Kind.SESSION.word) { it.getText(0) }.toSet()

    // Tags

    /** Tags that can be picked, oldest first. */
    fun tags(): List<Tag> = all(Kind.TAG, Tag.serializer()).sortedWith(compareBy({ it.createdAt }, { it.id }))

    /** The tag's name, also after it was deleted, so old sessions keep theirs. */
    fun tagName(id: String?): String? = id?.let { record(Kind.TAG, it) }?.let { json.decodeFromJsonElement(Tag.serializer(), it.body).name }

    /** Adds a tag, or returns the one that has this name in any case. null if the name is blank. */
    fun addTag(name: String, now: Long): Tag? {
        val clean = Tag.clean(name) ?: return null
        return transaction { tagNamed(clean) ?: Tag(newID(), clean, now).also { put(Kind.TAG, it.id, Tag.serializer(), it, now) } }
    }

    /** false if the name is blank or another tag has it. */
    fun renameTag(id: String, name: String, now: Long): Boolean {
        val clean = Tag.clean(name) ?: return false
        return transaction {
            val old = live(Kind.TAG, id)
            if (old == null || tagNamed(clean)?.let { it.id != id } == true) return@transaction false
            put(Kind.TAG, id, Tag.serializer(), json.decodeFromJsonElement(Tag.serializer(), old).copy(name = clean), now)
            true
        }
    }

    fun deleteTag(id: String, now: Long) = markDeleted(Kind.TAG, id, now)
    private fun tagNamed(name: String) = tags().firstOrNull { it.name.lowercase() == name.lowercase() }

    // Small values, such as the last choices

    fun note(key: String): String? = query("SELECT value FROM notes WHERE key = ?", key) { it.getText(0) }.firstOrNull()
    fun setNote(key: String, value: String?) =
        if (value == null) run("DELETE FROM notes WHERE key = ?", key)
        else run("INSERT INTO notes VALUES (?, ?) ON CONFLICT DO UPDATE SET value = excluded.value", key, value)

    // Syncing

    /** What the server has not seen yet, oldest change first. */
    fun unsynced(): List<Record> = records("WHERE unsynced = 1 ORDER BY changed_at, id")

    /** Call when the server has accepted exactly this version. If it changed again meanwhile it stays unsynced. */
    fun markSynced(r: Record) = run(
        "UPDATE records SET unsynced = 0 WHERE kind = ? AND id = ? AND changed_at = ? AND deleted = ? AND body = ?",
        r.kind.word, r.id, r.changedAt, r.deleted, r.body.toString(),
    )

    /** Takes a version from the server. A local change it has not seen is kept: that will be the last to arrive. */
    fun applyFromServer(r: Record) = run(
        """INSERT INTO records (kind, id, body, changed_at, deleted, unsynced) VALUES (?, ?, ?, ?, ?, 0)
           ON CONFLICT DO UPDATE SET body = excluded.body, changed_at = excluded.changed_at, deleted = excluded.deleted
           WHERE records.unsynced = 0""",
        r.kind.word, r.id, r.body.toString(), r.changedAt, r.deleted,
    )

    /**
     * Two devices can each make a tag called "chem" before they meet. The older
     * one stays, and sessions of the other move over. Every device picks the same.
     */
    fun mergeTags(now: Long) = transaction {
        val kept = mutableMapOf<String, String>()
        val moved = mutableMapOf<String, String>()
        for (tag in tags()) { // oldest first
            val first = kept.getOrPut(tag.name.lowercase()) { tag.id }
            if (first != tag.id) moved[tag.id] = first
        }
        if (moved.isEmpty()) return@transaction
        for (s in sessions()) moved[s.tagID]?.let { save(s.copy(tagID = it), now) }
        for (id in moved.keys) deleteTag(id, now)
    }

    /** Everything goes up again, for example after signing in to another server. */
    fun markAllUnsynced() = run("UPDATE records SET unsynced = 1")
    fun record(kind: Kind, id: String): Record? = records("WHERE kind = ? AND id = ?", kind.word, id).firstOrNull()

    /** All or nothing. Throwing inside undoes everything. */
    fun <T> transaction(work: () -> T): T = lock.withLock {
        if (inTransaction) return work()
        run("BEGIN IMMEDIATE")
        inTransaction = true
        try {
            return work().also { run("COMMIT") }
        } catch (e: Throwable) {
            runCatching { run("ROLLBACK") }
            throw e
        } finally {
            inTransaction = false
        }
    }

    private fun <T> all(kind: Kind, type: KSerializer<T>): List<T> =
        query("SELECT body FROM records WHERE kind = ? AND deleted = 0", kind.word) { it.getText(0) }
            .mapNotNull { runCatching { json.decodeFromString(type, it) }.getOrNull() }

    private fun live(kind: Kind, id: String): JsonObject? = record(kind, id)?.takeIf { !it.deleted }?.body

    private fun records(rest: String, vararg values: Any): List<Record> =
        query("SELECT kind, id, body, changed_at, deleted FROM records $rest", *values) { row ->
            Record(Kind.entries.first { it.word == row.getText(0) }, row.getText(1), json.parseToJsonElement(row.getText(2)).jsonObject, row.getLong(3), row.getLong(4) != 0L)
        }

    private fun <T> put(kind: Kind, id: String, type: KSerializer<T>, value: T, now: Long) = transaction {
        // Fields that a newer version put there are kept.
        val known = (0 until type.descriptor.elementsCount).map(type.descriptor::getElementName).toSet()
        val extra = record(kind, id)?.body.orEmpty().filterKeys { it !in known }
        val body = JsonObject(extra + json.encodeToJsonElement(type, value).jsonObject)
        run(
            """INSERT INTO records (kind, id, body, changed_at) VALUES (?, ?, ?, ?)
               ON CONFLICT DO UPDATE SET body = excluded.body, changed_at = excluded.changed_at, deleted = 0, unsynced = 1""",
            kind.word, id, body.toString(), now,
        )
    }

    private fun markDeleted(kind: Kind, id: String, now: Long) =
        run("UPDATE records SET deleted = 1, unsynced = 1, changed_at = ? WHERE kind = ? AND id = ? AND deleted = 0", now, kind.word, id)

    private fun run(sql: String, vararg values: Any) { query(sql, *values) { } }

    private fun <T> query(sql: String, vararg values: Any, read: (SQLiteStatement) -> T): List<T> = lock.withLock {
        val s = db.prepare(sql)
        try {
            values.forEachIndexed { i, v ->
                when (v) {
                    is String -> s.bindText(i + 1, v)
                    is Long -> s.bindLong(i + 1, v)
                    is Boolean -> s.bindLong(i + 1, if (v) 1 else 0)
                    else -> error("cannot store $v")
                }
            }
            buildList { while (s.step()) add(read(s)) }
        } finally {
            s.close()
        }
    }
}
