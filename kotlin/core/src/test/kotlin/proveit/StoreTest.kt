package proveit

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import java.time.DayOfWeek
import kotlin.test.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class StoreTest {
    private val f = Fixture()
    private val store = f.store
    private val now get() = f.clock.now
    private fun session() = Session(null, Plan.stopwatch, now, utc)

    @Test fun tagsAddRenameDelete() {
        val chem = store.addTag("  chem ", now)!!
        assertEquals("chem", chem.name)
        assertEquals(chem.id, store.addTag("Chem", now)?.id)
        assertNull(store.addTag(" \n ", now))
        f.clock.advance(seconds = 1)
        val essay = store.addTag("essay", now)!!
        assertFalse(store.renameTag(essay.id, "CHEM", now))
        assertTrue(store.renameTag(chem.id, "Chem", now))
        store.deleteTag(chem.id, now)
        assertEquals(listOf("essay"), store.tags().map { it.name })
        assertEquals("Chem", store.tagName(chem.id)) // old sessions keep the name
    }

    @Test fun renamingDoesNotReorderTags() {
        val a = store.addTag("a", now)!!
        f.clock.advance(seconds = 1); store.addTag("b", now)
        f.clock.advance(seconds = 1); store.renameTag(a.id, "z", now)
        assertEquals(listOf("z", "b"), store.tags().map { it.name })
    }

    @Test fun survivesReopening() {
        val dir = Files.createTempDirectory("proveit")
        try {
            val path = dir.resolve("x.db").toString()
            val s = Session("t", Plan.pomodoro(), now, utc).paused(now + 60_000)
            Store(BundledSQLiteDriver(), path).use { it.save(s, now) }
            Store(BundledSQLiteDriver(), path).use { assertEquals(listOf(s), it.sessions()) }
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test fun deletingLeavesAMarkerToSync() {
        val s = session()
        store.save(s, now)
        store.unsynced().forEach(store::markSynced)
        assertTrue(store.unsynced().isEmpty())
        store.deleteSession(s.id, now + 1000)
        assertTrue(store.sessions().isEmpty())
        assertEquals(listOf(true), store.unsynced().map { it.deleted })
    }

    @Test fun aChangeMadeWhileSendingIsSentAgain() {
        val s = session()
        store.save(s, now)
        val sent = store.unsynced().first()
        store.save(s.copy(tagID = "other"), now) // same clock reading on purpose
        store.markSynced(sent)
        assertEquals(1, store.unsynced().size)
    }

    @Test fun aFailedTransactionChangesNothing() {
        assertFailsWith<IllegalStateException> { store.transaction { store.addTag("x", now); error("oops") } }
        assertTrue(store.tags().isEmpty())
        assertNotNull(store.addTag("y", now)) // and it still works
    }

    @Test fun fieldsOfNewerVersionsAreKept() {
        val s = session().ended(now)
        store.save(s, now)
        val r = store.record(Store.Kind.SESSION, s.id)!!
        store.markSynced(r)
        store.applyFromServer(r.copy(body = JsonObject(r.body + ("mood" to JsonPrimitive("good")))))
        store.save(store.session(s.id)!!.copy(tagID = "t"), now)
        assertEquals(JsonPrimitive("good"), store.unsynced().single().body["mood"])
        store.save(store.session(s.id)!!.copy(tagID = null), now) // a known field can go away
        assertFalse("tagID" in store.unsynced().single().body)
    }

    @Test fun aYearOfSessionsLoadsFast() {
        store.transaction { for (i in 0 until 1100) store.save(Session(null, Plan.stopwatch, now - i * 28_800_000L, utc).let { it.ended(it.startedAt + 3_000_000) }, now) }
        val start = System.nanoTime()
        assertEquals(1100 * 3000.0, History(store.sessions(), Period.ALL, 0, now, utc, DayOfWeek.MONDAY).total)
        assertTrue(System.nanoTime() - start < 1_000_000_000)
    }

    @Test fun idsAreRandomAndFitPocketBase() {
        val ids = List(1000) { newID() }.toSet()
        assertEquals(1000, ids.size)
        assertTrue(ids.all { Regex("[a-z0-9]{15}").matches(it) })
    }

    @Test fun longTagsAreCutBetweenCharacters() = assertEquals("🎸".repeat(40), Tag.clean("🎸".repeat(50)))
}
