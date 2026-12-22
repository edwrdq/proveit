package proveit.desktop

import proveit.ui.*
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
        assertEquals(Page.Recording, m.page)
        pass(60, m)
        assertEquals("01", m.face.minutes)
        m.pauseOrResume(); pass(600, m); m.pauseOrResume()
        assertEquals("01", m.face.minutes) // a pause stops the clock
        pass(30, m)
        assertEquals(19, m.files.frames(m.lastID()).list()!!.size) // and the filming: slots 0 to 18
        m.end()
        val s = (m.page as Page.Finished).session
        assertEquals(90.0, s.length)
        assertEquals("chem", m.tagName(s))
        wait("the video") { m.video(s.id) is Video.Ready }
        assertTrue(m.files.video(s.id).exists() && !m.files.frames(s.id).exists())
        assertEquals("chem", launch().choice.let { c -> m.tags.first { it.id == c.tag }.name }) // remembered
        m.delete(s)
        wait("the files to go") { !m.files.folder(s.id).exists() }
        assertTrue(m.sessions.isEmpty())
    }
    private fun Model.lastID() = files.root.resolve("sessions").list()!!.single()

    @Test fun aSessionDeletedOnAnotherDeviceLosesItsFiles() {
        val m = launch(); val store = stores.last()
        fun done(): String { m.start(); pass(10, m); m.end(); return (m.page as Page.Finished).session.id.also { m.files.folder(it).mkdirs(); m.files.video(it).writeText("a video") } }
        val gone = done(); val kept = done()
        val unknown = m.files.folder("unknown").apply { mkdirs() }
        val r = store.record(Store.Kind.SESSION, gone)!!
        store.markSynced(r)
        store.applyFromServer(r.copy(deleted = true))
        m.people.account.synced()
        wait("the files to go") { !m.files.folder(gone).exists() }
        assertEquals(listOf(kept), m.sessions.map { it.id })
        assertTrue(m.files.video(kept).exists() && unknown.exists())
    }

    @Test fun aTimerEndsByItself() {
        val m = launch(); var said = 0
        m.timerDone = { said++ }
        m.choose(Choice(Plan.Mode.TIMER, timer = 1))
        m.start()
        m.resize()
        assertTrue(m.small)
        pass(59, m); assertEquals(Page.Recording, m.page)
        pass(30, m)
        assertEquals(60.0, (m.page as Page.Finished).session.length)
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
        val left = assertIs<Page.Leftover>(second.page)
        assertEquals(40.0, left.session.length, 5.0)
        second.carryOn(); second.look(false); Thread.sleep(1500); pass(10, second)
        assertEquals("1", second.face.hours) // the clock never stopped
        assertTrue(second.files.frames(left.session.id).list()!!.size > frames)
        second.end()
        wait("the video") { second.video(left.session.id) is Video.Ready }
    }

    @Test fun aSessionWithoutACameraStillCounts() {
        val m = launch()
        m.start(); pass(120, m); m.end()
        val s = (m.page as Page.Finished).session
        assertEquals(120.0, s.length)
        wait("the answer") { m.video(s.id) == Video.None }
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

/** What ffmpeg 9.1 prints on Windows, and what is asked of it there. */
class WindowsTest {
    @Test fun findsWebcams() {
        val list = """
            [in#0 @ 000001] "OBS Virtual Camera" (video)
            [in#0 @ 000001]   Alternative name "@device_sw_{860BB310-5D01-11D0-BD3B-00A0C911CE86}\{A3FCE0F5}"
            [in#0 @ 000001] "Integrated Camera" (video)
            [in#0 @ 000001]   Alternative name "@device_pnp_\\?\usb#vid_04f2&pid_b6be&mi_00#6&1#{65e8773d}\global"
            [in#0 @ 000001] "Microphone (Realtek)" (audio)
            [in#0 @ 000001]   Alternative name "@device_cm_{33D9A762}\wave_{1}"
        """.trimIndent()
        assertEquals(listOf("@device_pnp_\\\\?\\usb#vid_04f2&pid_b6be&mi_00#6&1#{65e8773d}\\global", "@device_sw_{860BB310-5D01-11D0-BD3B-00A0C911CE86}\\{A3FCE0F5}"), Windows.devices(list))
        assertEquals(emptyList(), Windows.devices("Could not enumerate video devices (or none found)."))
    }

    @Test fun filmsTheScreenItIsOn() {
        val (new, old) = Windows.grabs(65537, -1920, 0, 1920, 1080)
        assertContains(new, "gfxcapture=hmonitor=65537:max_framerate=5")
        assertEquals("-1920", old[old.indexOf("-offset_x") + 1]); assertEquals("1920x1080", old[old.indexOf("-video_size") + 1])
    }
}
