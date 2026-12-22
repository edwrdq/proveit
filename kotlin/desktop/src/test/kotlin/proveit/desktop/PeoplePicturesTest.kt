package proveit.desktop

import proveit.ui.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.time.ZoneId
import java.nio.file.Files as Disk
import kotlin.test.*
import proveit.*
import proveit.ui.Page as P

/** Draws the pages between people, in the light and in the dark, with made-up friends. */
class PeoplePicturesTest {
    init { loadType() }
    private val root = Disk.createTempDirectory("proveit-pictures").toFile()
    private val store = Files(root).let { Store(BundledSQLiteDriver(), it.database.path) }
    private val nothing = object : Eye { override fun open(again: Boolean): List<List<String>>? = null }
    private val images = File(System.getProperty("design"), "screens/images")
    private val edwrdq = Person("me", "edwrdq"); private val ann = Person("ann", "ann"); private val ben = Person("ben", "ben"); private val cat = Person("cat", "cat")
    private val mine = Session(store.addTag("chem", 1)!!.id, Plan.stopwatch, 1_797_900_000_000, ZoneId.of("UTC")).copy(endedAt = 1_797_905_040_000)

    private fun share(id: String, by: Person, minutes: Int, tag: String, kudos: Boolean = false) =
        Feed.Share(id, by, if (by == edwrdq) mine.id else null, 1.7979e12, "2026-12-21", minutes * 60.0, tag, true, 2, kudos, listOf("ann").filter { by == edwrdq }, listOf("g"))
    private val feed = Feed(
        listOf(ann, ben, cat), listOf(Person("dan", "dan")), emptyList(), listOf(Feed.Group("g", "library", "me", "k7mq2xwa", listOf(edwrdq, ann, cat))),
        listOf(Feed.Working(ann, "chem", false, 5040.0), Feed.Working(cat, "", true, 1500.0)),
        listOf(share("s1", ben, 190, "essay", true), share("s2", ann, 84, "chem"), share("s3", cat, 50, "reading")), listOf(share("s4", edwrdq, 84, "chem")),
    )
    private val room = Room("r", Plan.Mode.TIMER, 50, 0, false, here = true, people = listOf(edwrdq, ann, cat))

    private fun model(signedIn: Boolean = true) = Files(root).let { Model(it, store, nothing, nothing) }.also { m ->
        store.save(mine, 1)
        m.files.folder(mine.id).mkdirs(); images.resolve("d_clip.png").copyTo(m.files.still(mine.id), true)
        if (signedIn) m.people.pretend(Me("me", "edwrdq", "edwrdq@example.com", "p4xk9rtm", true, false, 42e6, 500e6, emptyList()), feed,
            mapOf("s1" to "d_mon", "s2" to "d_tue", "s3" to "d_thu", "s4" to "d_clip").mapValues { images.resolve("${it.value}.png").readBytes() })
    }

    private fun draw(name: String, width: Int = 1200, height: Int = 760, screen: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            Palette.dark = dark
            val scene = ImageComposeScene(width, height, Density(1f)) { CompositionLocalProvider(LocalStill provides true) { screen() } }
            val file = File(System.getProperty("pictures"), "people-$name${if (dark) "-dark" else ""}.png").apply { parentFile.mkdirs() }
            try { scene.render(); Thread.sleep(300); scene.render(1); Thread.sleep(100); file.writeBytes(scene.render(2).encodeToData()!!.bytes) } finally { scene.close(); Palette.dark = false }
        }
    }
    @AfterTest fun clean() { store.close(); root.deleteRecursively() }

    @Test fun signIn() = model(false).let { m -> draw("signin") { FriendsScreen(m) } }
    @Test fun friends() = model().let { m -> draw("friends") { FriendsScreen(m) }; draw("friends-small", 900, 600) { FriendsScreen(m) } }
    @Test fun group() = model().let { m -> draw("group") { GroupScreen(m, "g") } }
    @Test fun aRoomIsWaiting() = model().let { m ->
        m.people.account.pretend(m.people.me!!, feed.copy(groups = listOf(feed.groups[0].copy(room = room.copy(here = false, people = listOf(ann))))))
        draw("joining") { GroupScreen(m, "g") }
    }
    @Test fun someone() = model().let { m -> draw("someone") { SomeoneScreen(m, "ben") } }
    @Test fun add() = model().let { m -> draw("add") { AddFriendScreen(m) }; draw("newgroup") { NewGroupScreen(m) } }
    @Test fun shared() = model().let { m -> draw("shared") { SharedScreen(m, "s1") }; draw("gone") { SharedScreen(m, "nope") } }
    @Test fun settings() = model().let { m -> draw("me") { SettingsScreen(m) } }
    @Test fun audience() = model().let { m -> draw("audience") { AudienceScreen(m, mine) } }
    @Test fun together() = model().let { m ->
        draw("together") { TogetherScreen(m, "g") }
        m.people.together.pretend("g", room); draw("room") { WaitingScreen(m, "g") }
        m.people.together.pretend("g", room, System.currentTimeMillis() + 60_000); draw("countdown") { CountdownScreen(m) }
        m.people.voice.pretend(listOf(ann))
        m.people.together.pretend("g", room.copy(voice = mapOf("ann" to "on", "cat" to "muted")), null); draw("room-voice") { WaitingScreen(m, "g") }
        draw("recording-voice") { RecordingScreen(Face("0", "24", "chem"), m) { VoiceWords(m.people, "g", Palette.chalk) } }
    }
    @Test fun news() = draw("news") { NewsScreen(listOf("ann"), listOf("ben", "cat")) {} }
    @Test fun report() = model().let { m -> draw("report") { ReportScreen(m, "ben", null) } }

    @Test fun backTakesOnePageOff() {
        val m = model()
        m.friends(); m.go(P.Group("g")); m.go(P.Someone("ann"))
        m.back(); assertEquals(P.Group("g"), m.page)
        m.back(); m.back(); assertEquals(P.Start, m.page)
        m.back(); assertEquals(P.Start, m.page)
    }

    @Test fun aRoomLeadsIntoASession() {
        val m = model()
        m.friends(); m.go(P.Group("g")); m.go(P.Waiting("g"))
        m.people.together.pretend("g", room); m.tick()
        assertEquals(P.Waiting("g"), m.page)
        m.go(P.Together("g"))
        m.people.together.pretend("g", room, System.currentTimeMillis() + 1000); m.tick()
        assertEquals(P.Countdown, m.page)
        m.people.together.pretend("g", room, System.currentTimeMillis() - 10); m.startTogether()
        assertEquals(P.Recording, m.page)
        assertEquals("g", m.people.together.group)
        m.end()
        assertNull(m.people.together.group)
    }

    @Test fun aRoomThatIsOverLeadsBackToTheGroup() {
        val m = model()
        m.friends(); m.go(P.Group("g")); m.go(P.Waiting("g")); m.go(P.Together("g"))
        m.people.together.pretend("g", room); m.leaveRoom(); m.startTogether()
        // From the page that changes the time: that one is left alone, since without a room it opens a new one.
        m.back(); m.startTogether()
        assertEquals(P.Group("g"), m.page)
    }

    @Test fun signingOutForgetsTheSignIn() {
        val m = model(false)
        m.people.account.pretend(m.people.me ?: Me("me", "edwrdq", "", "", false, false, 0.0, 0.0, emptyList()), feed)
        m.people.account.signOut() // writes the file away
        assertFalse(root.resolve("account").exists())
    }
}
