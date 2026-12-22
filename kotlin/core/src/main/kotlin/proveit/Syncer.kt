package proveit

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl

/** The half of the server that syncing needs. The tests put a pretend server behind it. */
interface Remote {
    fun push(record: Store.Record)
    /** Records the server received at or after [since], oldest first. */
    fun pull(since: String?, page: Int): Pulled
}

/** [last] is when the server received the last of them, in the server's own words. */
data class Pulled(val records: List<Store.Record>, val last: String?, val more: Boolean)

/**
 * Brings the device's copy and the server's together.
 *
 * The rules are in server/README.md: send first, then fetch. The last change to
 * reach the server wins. Deletes are changes. Fetching starts a minute before
 * the last record seen, by the server's clock, so nothing slips through while
 * two devices send at once.
 */
class Syncer(private val store: Store, private val remote: Remote, private val account: String) {
    fun sync(now: Long) {
        if (store.note("sync.account") != account) {
            // A new account or server has none of this device's records yet.
            store.transaction {
                store.markAllUnsynced()
                store.setNote("sync.cursor", null)
                store.setNote("sync.account", account)
            }
        }
        push()
        pull()
        store.mergeTags(now)
        push()
    }

    private fun push() {
        for (record in store.unsynced()) {
            // A running session changes every few seconds. It goes up once it is over.
            if (record.kind == Store.Kind.SESSION && !record.deleted && "endedAt" !in record.body) continue
            remote.push(record)
            store.markSynced(record)
        }
    }

    private fun pull() {
        val cursor = store.note("sync.cursor")
        val since = cursor?.let(::overlap)
        var page = 1
        var newest = cursor
        while (true) {
            val got = remote.pull(since, page++)
            store.transaction { got.records.forEach(store::applyFromServer) }
            if (got.last != null && got.last > (newest ?: "")) newest = got.last
            if (!got.more) break
        }
        // Only now, so that a lost connection halfway repeats instead of skipping.
        store.setNote("sync.cursor", newest)
    }

    companion object {
        private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'")

        /** One minute earlier, in PocketBase's format: "2026-12-21 14:00:00.000Z". */
        internal fun overlap(cursor: String): String? =
            runCatching { LocalDateTime.parse(cursor, format).minusMinutes(1).format(format) }.getOrNull()
    }
}

/** The real server. */
class ServerRemote(private val server: Server, private val owner: String) : Remote {
    private val rows = "/api/collections/records/records"
    private val pageSize = 200

    override fun push(record: Store.Record) {
        val body = buildJsonObject {
            put("id", record.id); put("owner", owner); put("kind", record.kind.word); put("deleted", record.deleted)
            put("changedAt", record.changedAt); put("body", record.body)
        }
        try {
            server.send("PATCH", "$rows/${record.id}", body)
        } catch (e: ServerError) {
            if (e.status != 404) throw e
            server.send("POST", rows, body)
        }
    }

    override fun pull(since: String?, page: Int): Pulled {
        val query = (server.address + rows).toHttpUrl().newBuilder()
            .addQueryParameter("sort", "updated,id").addQueryParameter("perPage", "$pageSize")
            .addQueryParameter("page", "$page").addQueryParameter("skipTotal", "1")
            .apply { if (since != null) addQueryParameter("filter", "updated>='$since'") }.build().encodedQuery
        val items = runCatching { Server.parse(server.send("GET", "$rows?$query"))["items"]!!.jsonArray.map { it as JsonObject } }
            .getOrElse { throw it as? ServerError ?: Server.notOurs() }
        val records = items.mapNotNull { item ->
            val word = item["kind"]?.jsonPrimitive?.contentOrNull
            Store.Record(
                kind = Store.Kind.entries.firstOrNull { it.word == word } ?: return@mapNotNull null,
                id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                body = item["body"] as? JsonObject ?: return@mapNotNull null,
                changedAt = item["changedAt"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0,
                deleted = item["deleted"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }
        return Pulled(records, items.lastOrNull()?.get("updated")?.jsonPrimitive?.contentOrNull, items.size == pageSize)
    }
}
