package proveit

import kotlin.test.*
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** A server in memory with its own clock. */
private class FakeServer : Remote {
    private val rows = mutableMapOf<String, Pair<Store.Record, String>>()
    private var tick = 0
    var pushes = 0
    var offline = false
    private fun check() { if (offline) throw ServerError(0, "no connection") }

    override fun push(record: Store.Record) {
        check(); pushes++; tick++
        rows[record.id] = record to "2026-12-21 14:%02d:%02d.%03dZ".format(tick / 60000, tick / 1000 % 60, tick % 1000)
    }

    override fun pull(since: String?, page: Int): Pulled {
        check()
        val all = rows.values.filter { it.second >= (since ?: "") }.sortedBy { it.second }
        val part = all.drop((page - 1) * 2).take(2) // tiny pages, to test turning them
        return Pulled(part.map { it.first }, part.lastOrNull()?.second, all.size > page * 2)
    }
}

private class Device(val server: FakeServer, time: String = "2026-12-21T14:00:00Z") {
    val store = memory()
    val clock = TestClock(time)
    fun sync(account: String = "me") = Syncer(store, server, account).sync(clock.now)
    fun work(minutes: Int, tag: String? = null): Session {
        val k = Keeper(store, { clock.now }, { utc })
        k.start(Plan.stopwatch, tag)
        clock.advance(minutes)
        return k.end()!!
    }
}

class SyncTest {
    private val server = FakeServer()

    @Test fun offlineWorkArrivesLater() {
        val a = Device(server); val b = Device(server)
        server.offline = true
        repeat(5) { a.work(10) }
        assertFailsWith<ServerError> { a.sync() }
        assertEquals(5, a.store.sessions().size) // nothing lost, nothing waiting
        server.offline = false
        a.sync(); b.sync()
        assertEquals(a.store.sessions(), b.store.sessions())
        val before = server.pushes
        a.sync(); b.sync()
        assertEquals(before, server.pushes) // nothing is sent twice
    }

    @Test fun theLastToReachTheServerWinsWhateverTheClocksSay() {
        val a = Device(server); val b = Device(server, "2019-01-01T00:00:00Z")
        val chem = a.store.addTag("chem", a.clock.now)!!
        a.sync(); b.sync()
        a.store.renameTag(chem.id, "from a", a.clock.now)
        b.store.renameTag(chem.id, "from b", b.clock.now)
        a.sync(); b.sync(); a.sync()
        for (d in listOf(a, b)) assertEquals(listOf("from b"), d.store.tags().map { it.name })
    }

    @Test fun deletesArrive() {
        val a = Device(server); val b = Device(server)
        val s = a.work(10)
        a.sync(); b.sync()
        b.store.deleteSession(s.id, b.clock.now)
        b.sync(); a.sync()
        assertTrue(a.store.sessions().isEmpty())
        assertEquals(setOf(s.id), a.store.deletedSessions()) // so that its video can go
    }

    @Test fun aRunningSessionWaitsUntilItIsOver() {
        val a = Device(server)
        val k = Keeper(a.store, { a.clock.now }, { utc })
        k.start(Plan.stopwatch, null)
        a.sync()
        assertEquals(0, server.pushes)
        k.end()
        a.sync()
        assertEquals(1, server.pushes)
    }

    @Test fun sameTagMadeTwiceBecomesOne() {
        val a = Device(server); val b = Device(server, "2026-12-21T15:00:00Z")
        val first = a.store.addTag("chem", a.clock.now)!!
        val second = b.store.addTag("Chem", b.clock.now)!!
        b.work(10, second.id)
        a.sync(); b.sync(); a.sync()
        for (d in listOf(a, b)) {
            assertEquals(listOf(first.id), d.store.tags().map { it.id })
            assertEquals(listOf<String?>(first.id), d.store.sessions().map { it.tagID })
        }
    }

    @Test fun anotherAccountGetsEverythingFromTheStart() {
        val a = Device(server)
        a.work(10)
        a.sync("one")
        val other = FakeServer()
        Syncer(a.store, other, "two").sync(a.clock.now)
        assertEquals(1, other.pushes)
    }

    @Test fun overlapIsOneMinuteOfServerTime() {
        assertEquals("2026-12-21 13:59:30.123Z", Syncer.overlap("2026-12-21 14:00:30.123Z"))
        assertNull(Syncer.overlap("rubbish"))
    }

    @Test fun addressesAsPeopleTypeThem() {
        assertEquals("https://example.com", Server.address(" example.com/ "))
        assertEquals("http://192.168.1.5:8090", Server.address("http://192.168.1.5:8090"))
        for (bad in listOf("", "ftp://x", "a b")) assertNull(Server.address(bad))
    }

    /** Against a real server, which server/test/kotlin.mjs starts. */
    @Test @EnabledIfEnvironmentVariable(named = "PROVEIT_TEST_SERVER", matches = ".+")
    fun twoDevicesMeetOnARealServer() {
        val address = System.getenv("PROVEIT_TEST_SERVER")
        val me = Server(address, System.getenv("PROVEIT_TEST_TOKEN")).refresh()
        val remote = ServerRemote(Server(address, me.token), me.record.id)
        val a = memory(); val b = memory(); val now = System.currentTimeMillis()
        fun meet(vararg stores: Store) = stores.forEach { Syncer(it, remote, me.record.id).sync(now) }
        val tag = a.addTag("chem \"quoted\" é", now)!!
        val s = Session(tag.id, Plan.pomodoro(), now, utc).ended(now + 600_000)
        a.save(s, now)
        meet(a, b)
        assertEquals("chem \"quoted\" é", b.tagName(tag.id))
        assertEquals(listOf(s), b.sessions())
        b.deleteSession(s.id, now)
        meet(b, a)
        assertTrue(a.sessions().isEmpty())
    }
}
