package proveit

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

class PeopleTest {
    private class Here : Account.Secrets { var text: String? = null; override fun read() = text; override fun write(text: String?) { this.text = text } }

    @Test fun aRoomGivesItsPlan() {
        fun room(mode: String, work: Int, rest: Int, left: String = "null") =
            Server.read<Room>("""{"id":"r","mode":"$mode","work":$work,"rest":$rest,"started":false,"startsIn":4980,"left":$left,"here":true,"people":[{"id":"a","username":"ann"}],"new":1}""")
        assertEquals(Plan.stopwatch, room("stopwatch", 0, 0).plan)
        assertEquals(Plan.pomodoro(40, 7), room("pomodoro", 40, 7).plan)
        assertEquals(Plan.timer(30), room("timer", 50, 0, "1790").plan)
        assertEquals(Plan.timer(1), room("timer", 50, 0, "4").plan)
        assertEquals("1 minute", room("timer", 1, 0).words)
    }

    @Test fun startsOnceAtTheRightMoment() {
        var t = 1000L; val account = Account(memory(), Here()) { t }; val together = Together(account, { t }) { it() }
        val room = Room("r", Plan.Mode.TIMER, 50, 0, false, here = true, people = emptyList())
        together.pretend("g", room, 6000)
        assertNull(together.due())
        t = 6010
        assertEquals(Plan.timer(50), together.due())
        assertNull(together.due())
        assertEquals("g", together.group) // the seat is kept until the session ends
        together.pretend("g", room, 6000); t = 20_000
        assertNull(together.due()) // asleep in between
    }

    /** server/test/kotlin.mjs starts the server: two people who are strangers at first. */
    @Test @EnabledIfEnvironmentVariable(named = "PROVEIT_TEST_TOKEN2", matches = ".+")
    fun peopleOnARealServer() {
        val address = System.getenv("PROVEIT_TEST_SERVER"); val dir = Files.createTempDirectory("proveit-people").toFile()
        class Phone(token: String) {
            val store = memory()
            val account = Server(address, System.getenv(token)).refresh().let { Account(store, Here().apply { text = """{"address":"$address","token":"${it.token}","id":"${it.record.id}"}""" }) }
            val footage = object : Uploads.Footage {
                override fun video(session: String) = dir.resolve("$token-$session.mp4")
                override fun still(session: String) = dir.resolve("$token-$session.jpg")
            }
            val uploads = Uploads(store, account, footage)
            val together = Together(account) { it() }
            fun session() = Session(null, Plan.stopwatch, 1_797_900_000_000, utc).ended(1_797_900_600_000).also {
                store.save(it, 1); footage.video(it.id).writeText("a video"); footage.still(it.id).writeText("a still")
            }
        }
        try {
            val ann = Phone("PROVEIT_TEST_TOKEN"); val ben = Phone("PROVEIT_TEST_TOKEN2")
            ann.account.loadMe(); ben.account.loadMe()
            ann.account.act("POST", "/friends", buildJsonObject { put("code", ben.account.me!!.code) })
            ben.account.loadFeed()
            assertEquals("ann", ben.account.feed.asking.single().username)
            ben.account.act("POST", "/friends/${ann.account.me!!.id}/accept")

            // Sharing sends the files, and changing who sees it does not send them again.
            val s = ann.session()
            ann.uploads.share(s, "chem", listOf(ben.account.me!!.id), emptyList())
            ann.uploads.run()
            assertTrue(ann.uploads.jobs.isEmpty(), "${ann.uploads.jobs}")
            ben.account.loadFeed()
            val got = ben.account.feed.shares.single()
            assertEquals("chem", got.tag)
            assertEquals("a still", String(ben.account.still(got.id)!!))
            assertEquals("a video", String(Server.fetch(ben.account.links(got.id).video)))
            assertEquals(s.id, ann.account.feed.mine.single().session)
            assertFalse(ann.uploads.backsUp)

            // Backup: everything goes up, and comes back where it is missing.
            val two = ann.session()
            ann.uploads.setBackup(true)
            ann.uploads.run { ann.store.sessions() }
            assertEquals(setOf(s.id, two.id), ann.uploads.saved!!.keys)
            ann.footage.video(two.id).delete()
            assertEquals(listOf(two), ann.uploads.missing(ann.store.sessions()))
            ann.uploads.bringBack(ann.uploads.missing(ann.store.sessions()))
            assertEquals("a video", ann.footage.video(two.id).readText())
            ann.uploads.deleteBackups()
            assertTrue(ann.uploads.saved!!.isEmpty() && !ann.uploads.backsUp)
            assertEquals("a video", String(Server.fetch(ben.account.links(got.id).video))) // what is shared stays

            // Studying together.
            ann.account.act("POST", "/groups", buildJsonObject { put("name", "library") })
            val g = ann.account.feed.groups.single()
            ben.account.act("POST", "/groups/join", buildJsonObject { put("code", g.code) })
            ann.together.join(g.id, Plan.timer(50))
            ben.together.join(g.id, Plan.stopwatch) // lands in the room there is
            assertEquals("50 minutes", ben.together.room!!.words)
            ben.together.change(Plan.pomodoro(40, 7))
            ben.together.start()
            ann.together.poll()
            assertTrue(Math.abs(ann.together.startsAt!! - ben.together.startsAt!!) < 500)
            val end = System.currentTimeMillis() + 8000
            var plan: Plan? = null
            while (plan == null && System.currentTimeMillis() < end) { plan = ann.together.due(); Thread.sleep(20) }
            assertEquals(Plan.pomodoro(40, 7), plan)
            // Voice, with a pretend WebRTC that is connected once both have the other's words.
            class Pretend : Sound {
                var on = false; var open = 0
                override fun start() { on = true }
                override fun mute(on: Boolean) {}
                override fun stop() { on = false }
                override fun open(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Sound.Event) -> Unit) = object : Sound.Line {
                    init { open++; found(CallNote.Candidate("way", "0", 0)) }
                    override fun offer() = "offer"
                    override fun answer(sdp: String) = "answer".also { check(sdp == "offer") }
                    override fun accept(sdp: String) = sdp == "answer"
                    override fun add(candidates: List<CallNote.Candidate>) { check(candidates.single().sdp == "way"); event(Sound.Event.CONNECTED) }
                    override fun close() { open-- }
                }
            }
            fun wait(what: String, ok: () -> Boolean) { val until = System.currentTimeMillis() + 8000; while (!ok()) { if (System.currentTimeMillis() > until) fail(what); Thread.sleep(50) } }
            val sounds = listOf(Pretend(), Pretend())
            val (va, vb) = listOf(ann, ben).zip(sounds).map { (p, sound) -> Voice(p.account, sound) { Thread(it).start() } }
            va.toggle(g.id); vb.toggle(g.id)
            wait("both hear each other") { va.hears.map { it.username } == listOf("ben") && vb.hears.map { it.username } == listOf("ann") }
            vb.mute(); wait("seen as muted") { ann.together.let { Server(address, System.getenv("PROVEIT_TEST_TOKEN")).ask<Map<String, Room>>("GET", "/api/proveit/groups/${g.id}/room")["room"]!!.voice[ben.account.me!!.id] } == "muted" }
            vb.toggle(g.id); assertFalse(vb.isOn)
            wait("gone") { va.hears.isEmpty() && sounds.all { it.open == if (it === sounds[0]) 0 else it.open } && !sounds[1].on }
            vb.toggle(g.id); wait("back") { va.hears.size == 1 && vb.hears.size == 1 }
            ann.together.leave(); ben.together.leave()
            wait("the room is over") { !va.isOn && !vb.isOn && sounds.none { it.on } }
            ann.account.loadFeed()
            assertNull(ann.account.feed.groups.single().room)

            // Working now.
            ann.account.change(buildJsonObject { put("showsWorking", true) })
            ann.account.report(Session(null, Plan.timer(50), System.currentTimeMillis() - 600_000, utc), "chem")
            ben.account.loadFeed()
            assertTrue(ben.account.feed.working.single().let { it.tag == "chem" && it.running in 599.0..603.0 })
            ann.account.signOut()
            assertTrue(!ann.account.isSignedIn && ann.account.feed == Feed() && ann.store.sessions().size == 2)
        } finally { dir.deleteRecursively() }
    }
}
