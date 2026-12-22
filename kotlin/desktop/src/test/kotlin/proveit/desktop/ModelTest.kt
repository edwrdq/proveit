package proveit.desktop

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.nio.file.Files as Disk
import kotlin.test.*
import proveit.Plan
import proveit.Store

/** The whole app without its window. ffmpeg's test picture stands in for the webcam, and the clock is moved by hand. */
class ModelTest {
    private val root: File = Disk.createTempDirectory("proveit-model").toFile()
    private val fake = Webcam { listOf(listOf("-re", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=10")) }
    private val models = mutableListOf<Model>()
    private var screen: Eye = object : Eye { override fun open(again: Boolean): List<List<String>>? = null }
    private var time = 1_790_000_000_000L
    private val stores = mutableListOf<Store>()
    private fun launch(): Model = Files(root).let { Model(it, Store(BundledSQLiteDriver(), it.database.path).also(stores::add), fake, screen, now = { time }).also(models::add) }
    private fun pass(seconds: Int, m: Model) = repeat(seconds * 2) { time += 500; m.tick() }
    private fun wait(what: String, until: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!until()) { check(System.nanoTime() < end) { "waited too long for $what" }; Thread.sleep(20) }
    }
    @AfterTest fun clean() { models.forEach { it.lookAway() }; stores.forEach { it.close() }; root.deleteRecursively() }

    @Test fun aSessionFromStartToVideoToGone() {
        val m = launch()
        m.look(false)
        wait("a picture") { m.preview != null }
        m.addTag("chem")
        m.start()
        assertEquals(Model.Page.Recording, m.page)
        pass(60, m)
        assertEquals("01", m.face.minutes)
        m.pauseOrResume(); pass(600, m); m.pauseOrResume()
        assertEquals("01", m.face.minutes) // a pause stops the clock
        pass(30, m)
        assertEquals(19, m.files.frames(m.lastID()).list()!!.size) // and the filming: slots 0 to 18
        m.end()
        val s = (m.page as Model.Page.Finished).session
        assertEquals(90.0, s.length)
        assertEquals("chem", m.tagName(s))
        wait("the video") { m.video(s.id) is Model.Video.Ready }
        assertTrue(m.files.video(s.id).exists() && !m.files.frames(s.id).exists())
        assertEquals("chem", launch().choice.let { c -> m.tags.first { it.id == c.tag }.name }) // remembered
        m.delete(s)
        wait("the files to go") { !m.files.folder(s.id).exists() }
        assertTrue(m.sessions.isEmpty())
    }
    private fun Model.lastID() = files.root.resolve("sessions").list()!!.single()

    @Test fun aTimerEndsByItself() {
        val m = launch(); var said = 0
        m.timerDone = { said++ }
        m.choose(Choice(Plan.Mode.TIMER, timer = 1))
        m.start()
        m.resize()
        assertTrue(m.small)
        pass(59, m); assertEquals(Model.Page.Recording, m.page)
        pass(30, m)
        assertEquals(60.0, (m.page as Model.Page.Finished).session.length)
        assertFalse(m.small)
        assertEquals(1, said)
    }

    @Test fun beingKilledLosesNothing() {
        val first = launch()
        first.look(false); wait("the camera") { first.preview != null }
        first.start(); pass(40, first)
        val frames = first.files.frames(first.lastID()).list()!!.size
        time += 3_600_000 // killed here, and opened again an hour later
        first.lookAway()
        val second = launch()
        second.look(false)
        val left = assertIs<Model.Page.Leftover>(second.page)
        assertEquals(40.0, left.session.length, 5.0)
        second.carryOn(); second.look(false); Thread.sleep(1500); pass(10, second)
        assertEquals("1", second.face.hours) // the clock never stopped
        assertTrue(second.files.frames(left.session.id).list()!!.size > frames)
        second.end()
        wait("the video") { second.video(left.session.id) is Model.Video.Ready }
    }

    @Test fun aSessionWithoutACameraStillCounts() {
        val m = launch()
        m.start(); pass(120, m); m.end()
        val s = (m.page as Model.Page.Finished).session
        assertEquals(120.0, s.length)
        wait("the answer") { m.video(s.id) == Model.Video.None }
    }

    @Test fun offMeansOff() {
        val lens = Lens(fake)
        lens.on(preview = true); wait("a picture") { lens.picture != null }
        lens.off()
        Thread.sleep(300)
        assertNull(lens.picture); assertNull(lens.shot())
        assertFalse(ProcessHandle.current().descendants().anyMatch { it.info().command().orElse("").endsWith("ffmpeg") && it.isAlive })
    }

    @Test fun sayingNoToTheScreenGoesBackToTheWebcam() {
        val m = launch()
        m.choose(m.choice.copy(film = Source.SCREEN)); m.look(false)
        wait("the webcam to be picked") { m.tick(); m.choice.film == Source.DESK }
    }

    @Test fun filmsTheScreenOnlyWhenPicked() {
        var asked = 0; var closed = 0
        screen = object : Eye {
            override fun open(again: Boolean): List<List<String>> { asked++; return fake.open(again) }
            override fun close() { closed++ }
        }
        val m = launch()
        m.look(false); wait("a picture") { m.preview != null }
        assertEquals(0, asked)
        m.choose(m.choice.copy(film = Source.SCREEN)); m.look(false)
        wait("the screen") { m.preview != null }
        m.start(); m.look(false); pass(20, m)
        m.pauseOrResume(); m.look(false); m.pauseOrResume(); m.look(false)
        assertEquals(1, asked) // a pause does not ask again
        assertTrue(m.files.frames(m.lastID()).list()!!.isNotEmpty())
        m.end(); m.look(false)
        wait("it to be closed") { closed == 1 }
    }

    @Test fun readsThePortalsAnswer() {
        assertEquals(42L, ScreenShare.firstNode(listOf(arrayOf(org.freedesktop.dbus.types.UInt32(42), emptyMap<String, Any>()))))
        assertNull(ScreenShare.firstNode(emptyList<Any>())); assertNull(ScreenShare.firstNode(null))
    }
}
