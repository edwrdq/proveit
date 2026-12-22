package proveit.desktop

import androidx.compose.runtime.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import proveit.*

/**
 * The state of the app and everything that can happen to it. Screens read it
 * and call its functions. Reading a mutableStateOf value in a screen makes
 * Compose redraw that screen when the value changes.
 */
class Model(
    val files: Files,
    private val store: Store,
    webcam: Eye = Webcam(),
    screen: Eye = ScreenShare({ store.note("screen") }, { store.setNote("screen", it) }),
    private val film: Film = Film(),
    private val now: () -> Long = System::currentTimeMillis,
) : StartActions, RecordingActions {
    sealed interface Page {
        data object Start : Page
        data object Recording : Page
        data class Leftover(val session: Session) : Page
        data class Finished(val session: Session) : Page
        data object History : Page
        data class Day(val day: LocalDate) : Page
        // Between people. They lie on top of each other, and `back` takes the top one off.
        data object Friends : Page
        data object AddFriend : Page
        data object NewGroup : Page
        data object Settings : Page
        data class Someone(val id: String) : Page
        data class Group(val id: String) : Page
        data class Shared(val id: String) : Page
        data class Audience(val session: Session) : Page
        data class Report(val user: String?, val share: String?) : Page
        data class Together(val group: String) : Page
        data class Waiting(val group: String) : Page
        data object Countdown : Page
    }

    var page by mutableStateOf<Page>(Page.Start); private set
    var tags by mutableStateOf(store.tags()); private set
    var sessions by mutableStateOf<List<Session>>(emptyList()); private set
    var choice by mutableStateOf(load()); private set
    var face by mutableStateOf(Face("0", "00", null)); private set
    /** The corner timer instead of the window. */
    var small by mutableStateOf(false); private set
    // Kept here so that `back` from a day finds the same week.
    var period by mutableStateOf(Period.WEEK)
    var offset by mutableStateOf(0)

    /** What became of each session's video. */
    sealed interface Video {
        data object Making : Video
        data class Ready(val seconds: Int) : Video
        data object None : Video
        data object Failed : Video
    }
    private val videos = mutableStateMapOf<String, Video>()
    /** Called when a timer runs out. */
    var timerDone: () -> Unit = {}

    private val desk = Lens(webcam)
    // Saying no to the desktop's question goes back to the webcam. During a session it only stops the filming.
    @Volatile private var screenRefused = false
    private val screen = Lens(screen) { screenRefused = true }
    private val lens get() = if (choice.film == Source.SCREEN) screen else desk
    /** What would be filmed now, for the start screen. */
    val preview get() = lens.picture

    /** Opens what is picked while it is needed, and nothing else. */
    fun look(minimized: Boolean) {
        val previewing = page == Page.Start && !minimized
        // The screen stays open in a pause, or the desktop might ask again after it.
        val wanted = previewing || (page == Page.Recording && (!face.paused || choice.film == Source.SCREEN))
        (if (lens === desk) screen else desk).off()
        if (wanted) lens.on(previewing) else lens.off()
    }
    fun lookAway() { desk.off(); screen.off() }

    val people = People(store, files, now) { sessions }
    private val under = ArrayDeque<Page>()
    fun go(to: Page) { under.addLast(page); page = to }
    fun back() { page = under.removeLastOrNull() ?: Page.Start }
    override fun friends() = go(Page.Friends)

    private val keeper = Keeper(store, now)
    // Videos are made one at a time, away from the screen.
    private val maker = Executors.newSingleThreadExecutor { Thread(it, "maker").apply { isDaemon = true } }
    private var lastSlot = -1
    private var lastSave = 0L

    init {
        when (val left = keeper.recover()) {
            Keeper.Leftover.Nothing -> {}
            is Keeper.Leftover.Finished -> page = Page.Finished(left.session)
            is Keeper.Leftover.Interrupted -> page = Page.Leftover(left.session)
        }
        reload()
        people.account.synced = { reload() }
        // Videos that were not done when the app was closed.
        for (s in sessions) if (files.frames(s.id).exists()) make(s.id)
    }

    private fun reload() {
        tags = store.tags()
        sessions = store.sessions().filter { !it.isRunning }
        if (tags.none { it.id == choice.tag }) choice = choice.copy(tag = null)
    }

    // choosing

    private fun load() = store.note("choice")?.let { runCatching { Json.decodeFromString<Choice>(it) }.getOrNull() } ?: Choice()

    override fun choose(choice: Choice) {
        this.choice = choice.copy(timer = choice.timer.coerceIn(1, 999), work = choice.work.coerceIn(1, 999), rest = choice.rest.coerceIn(1, 999))
        store.setNote("choice", Json.encodeToString(this.choice))
    }

    override fun addTag(name: String) {
        val tag = store.addTag(name, now()) ?: return
        reload()
        choose(choice.copy(tag = tag.id))
        people.syncSoon()
    }
    override fun renameTag(id: String, name: String) { store.renameTag(id, name, now()); reload(); people.syncSoon() }
    override fun deleteTag(id: String) { store.deleteTag(id, now()); reload(); people.syncSoon() }
    fun tagName(s: Session): String? = store.tagName(s.tagID)

    // a session

    override fun start() = begin(choice.plan)
    private fun begin(plan: Plan) = record(keeper.start(plan, choice.tag), -1)

    private fun record(session: Session, slot: Int) {
        files.frames(session.id).mkdirs()
        lastSlot = slot
        refresh()
        under.clear()
        page = Page.Recording
        report(session)
    }

    private var reported = 0L
    /** Tells friends, if they may know. */
    private fun report(session: Session?) { reported = now(); val tag = session?.let(::tagName); people.later { people.account.report(session, tag) } }

    // studying together

    /** Opens a room or joins it. Waits for the server. */
    fun join(group: String) {
        people.together.join(group, choice.plan)
        page = Page.Waiting(group)
        under.clear(); under.addAll(listOf(Page.Start, Page.Friends, Page.Group(group)))
        people.later { while (people.together.group == group && people.together.room != null) { Thread.sleep(2000); people.together.poll() } }
    }
    fun leaveRoom() = people.together.leave() // the page follows in [tick]

    /** Call often while in a room. */
    fun startTogether() {
        val plan = people.together.due()
        if (plan != null) return begin(plan)
        val waiting = page is Page.Waiting || page == Page.Countdown || page is Page.Together && people.together.room != null
        if (!waiting) return
        if (people.together.room == null) {
            // Left, or it is over: back to the group.
            if (page is Page.Together) under.removeLastOrNull()
            back()
        } else if (people.together.startsAt != null) { if (page != Page.Countdown) { if (page is Page.Together) under.removeLastOrNull(); page = Page.Countdown } }
    }

    /** Call about twice a second. */
    fun tick() {
        if (screenRefused) { screenRefused = false; if (page == Page.Start) choose(choice.copy(film = Source.DESK)) }
        startTogether()
        val session = keeper.current ?: return
        if (page != Page.Recording) return
        val t = now()
        // The server forgets after 4 hours without a word.
        if (t - reported > 3_600_000) report(session)
        val end = session.timerEnd
        // Every few seconds, note that we are alive.
        if ((end != null && end <= t) || t - lastSave >= 5000) {
            lastSave = t
            keeper.tick()?.let { finish(it); timerDone(); return }
        }
        val slot = session.frameSlot(t)
        if (slot != null && slot > lastSlot) lens.shot()?.let { jpeg ->
            // A full disk must not stop the clock.
            runCatching { files.saveFrame(session.id, slot, jpeg) }.onSuccess { lastSlot = slot }.onFailure { System.err.println("frame: ${it.message}") }
        }
        refresh()
    }

    private fun refresh() {
        val session = keeper.current ?: return
        val reading = session.reading(now()); val (hours, minutes) = Words.clock(reading)
        face = Face(hours, minutes, tagName(session), session.isPaused, reading.onBreak)
    }

    override fun pauseOrResume() { if (keeper.current?.isPaused == true) keeper.resume() else keeper.pause(); refresh(); report(keeper.current) }
    override fun end() { keeper.end()?.let(::finish) }
    override fun resize() { small = !small && page == Page.Recording }

    private fun finish(session: Session) {
        small = false
        report(null)
        people.together.leave()
        reload()
        people.syncSoon()
        page = Page.Finished(session)
        make(session.id)
    }

    fun carryOn() { keeper.carryOn(); keeper.current?.let { record(it, files.lastSlot(it.id)) } }
    fun endLeftover() { keeper.endWhereItStopped()?.let(::finish) }

    // footage

    private fun make(id: String) {
        videos[id] = Video.Making
        maker.execute {
            videos[id] = when (film.make(files.folder(id))) {
                Film.Result.READY -> Video.Ready(film.seconds(files.video(id)))
                Film.Result.NOTHING_FILMED -> Video.None
                Film.Result.FAILED -> Video.Failed
            }
            if (videos[id] is Video.Ready && people.uploads.backsUp) people.send()
        }
    }

    fun video(id: String): Video? {
        videos[id]?.let { return it }
        if (!files.video(id).exists()) return Video.None
        return null // [look] finds out how long it is
    }
    fun look(id: String) { if (videos[id] == null && files.video(id).exists()) maker.execute { videos[id] = Video.Ready(film.seconds(files.video(id))) } }

    /** Copies the video to the videos folder. Gives back whether it worked. */
    fun saveVideo(s: Session): Boolean = runCatching { files.video(s.id).copyTo(videoFile(s.startedAt, tagName(s)), overwrite = true) }.onFailure { System.err.println("save: ${it.message}") }.isSuccess

    /** Somebody's video, because they were asked for it. Waits for the server. */
    fun saveVideo(share: Feed.Share) = Server.fetch(people.account.links(share.id).video, videoFile(share.startedAt.toLong(), share.by.username))

    private fun videoFile(startedAt: Long, name: String?): File {
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm").format(Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()))
        val safe = name?.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "-")
        return userFolder("VIDEOS", "Videos").apply { mkdirs() }.resolve(listOfNotNull("proveit", time, safe).joinToString(" ") + ".mp4")
    }
    fun export() = people.account.export(userFolder("DOWNLOAD", "Downloads").apply { mkdirs() }.resolve("proveit-export.json"))
    fun copy(text: String) { Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }

    /** Puts the video on the clipboard, to paste into a chat. Linux has no share sheet. */
    fun copyVideo(s: Session): Boolean = runCatching {
        val list = listOf(files.video(s.id))
        Toolkit.getDefaultToolkit().systemClipboard.setContents(object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.javaFileListFlavor
            override fun getTransferData(f: DataFlavor): Any = list
        }, null)
    }.isSuccess

    // history

    fun home() { page = Page.Start }
    override fun history() { period = Period.WEEK; offset = 0; page = Page.History }
    fun backToHistory() { page = Page.History }
    fun open(day: LocalDate) { page = Page.Day(day) }
    fun retag(s: Session, tag: String?) { store.save(s.copy(tagID = tag), now()); reload(); people.syncSoon() }
    fun delete(s: Session) {
        store.deleteSession(s.id, now())
        people.uploads.cancel(s.id)
        people.syncSoon()
        // Behind a video that may be in the making.
        maker.execute { files.folder(s.id).deleteRecursively(); videos.remove(s.id) }
        reload()
        (page as? Page.Day)?.let { p -> if (sessions.none { it.day == p.day.toString() }) page = Page.History }
    }

    companion object {
        fun open(files: Files): Model {
            files.root.mkdirs()
            return Model(files, Store(BundledSQLiteDriver(), files.database.path))
        }

        private fun userFolder(kind: String, usual: String): File {
            val said = runCatching { ProcessBuilder("xdg-user-dir", kind).start().inputStream.bufferedReader().readText().trim() }.getOrNull()
            return File(said?.ifEmpty { null } ?: (System.getProperty("user.home") + "/" + usual))
        }
    }
}
