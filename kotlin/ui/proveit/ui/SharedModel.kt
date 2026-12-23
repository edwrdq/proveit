package proveit.ui

import androidx.compose.runtime.*
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import proveit.*

@Serializable enum class Source { DESK, SCREEN }

/** What is picked on the start screen. Remembered for next time. */
@Serializable
data class Choice(
    val mode: Plan.Mode = Plan.Mode.STOPWATCH, val tag: String? = null, val timer: Int = 50, val work: Int = 25, val rest: Int = 5,
    /** Only on a computer. The screen is never filmed unless somebody picks it: it can show messages and passwords. */
    val film: Source = Source.DESK,
) {
    val plan get() = when (mode) {
        Plan.Mode.STOPWATCH -> Plan.stopwatch
        Plan.Mode.TIMER -> Plan.timer(timer)
        Plan.Mode.POMODORO -> Plan.pomodoro(work, rest)
    }
}

/** What a running session shows. */
data class Face(val hours: String, val minutes: String, val tag: String?, val paused: Boolean = false, val onBreak: Boolean = false)

/** What became of a session's video. */
sealed interface Video {
    data object Making : Video
    data class Ready(val seconds: Int) : Video
    data object None : Video
    data object Failed : Video
}

sealed interface Page {
    data object Start : Page
    data object Recording : Page
    data class Leftover(val session: Session) : Page
    data class Finished(val session: Session) : Page
    // The rest lie on top of each other, and going back takes the top one off.
    data object History : Page
    data class Day(val day: LocalDate) : Page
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
    // Only on a phone.
    data object Look : Page
    data object Remind : Page
    data class Card(val session: Session) : Page
}

/**
 * The state of the app and everything that can happen to it, for every system.
 * Screens read it and call its functions. Reading a mutableStateOf value in a
 * screen makes Compose redraw that screen when the value changes.
 *
 * What only one system can do is `abstract` or `open` here, like the methods of
 * an interface. A subclass calls [launch] when it is ready.
 */
abstract class SharedModel(val files: Files, protected val store: Store, sound: Sound, protected val now: () -> Long) {
    var page by mutableStateOf<Page>(Page.Start); protected set
    var tags by mutableStateOf(store.tags()); private set
    var sessions by mutableStateOf<List<Session>>(emptyList()); private set
    var choice by mutableStateOf(load()); private set
    var face by mutableStateOf(Face("0", "00", null)); protected set
    // Kept here so that going back from a day finds the same week.
    var period by mutableStateOf(Period.WEEK)
    var offset by mutableStateOf(0)
    private val videos = mutableStateMapOf<String, Video>()
    /** Called when a timer runs out. */
    var timerDone: () -> Unit = {}

    // what every system does its own way

    /** Makes the video and the still out of the frames in a session's folder. Takes a while. */
    protected abstract fun film(folder: File): Video
    /** How long a video is. */
    protected abstract fun seconds(video: File): Int
    /** What the camera sees now, or null if it has nothing yet. Asked again until there is something. */
    protected abstract fun shot(): ByteArray?
    /** The running session began, paused, went on or ended. */
    protected open fun changed() {}
    /** Sessions or tags are others now. */
    protected open fun reloaded() {}

    val people = People(store, files, sound, now) { sessions }
    protected val under = ArrayDeque<Page>()
    fun go(to: Page) { under.addLast(page); page = to }
    fun back() { page = under.removeLastOrNull() ?: Page.Start }
    fun friends() = go(Page.Friends)
    fun home() { under.clear(); page = Page.Start }
    fun history() { period = Period.WEEK; offset = 0; home(); go(Page.History) }
    fun open(day: LocalDate) = go(Page.Day(day))

    private val keeper = Keeper(store, now)
    /** The running session. */
    val current get() = keeper.current
    // Videos are made one at a time, away from the screen.
    private val maker = Executors.newSingleThreadExecutor { Thread(it, "maker").apply { isDaemon = true } }
    private var lastSlot = -1
    private var lastSave = 0L

    protected fun launch() {
        val left = keeper.recover()
        reload()
        dropDeleted()
        people.account.synced = { dropDeleted(); reload() }
        // Videos that were not done when the app was closed.
        for (s in sessions) if (files.frames(s.id).exists()) make(s.id)
        when (left) {
            Keeper.Leftover.Nothing -> {}
            is Keeper.Leftover.Finished -> { page = Page.Finished(left.session); report(null) }
            is Keeper.Leftover.Interrupted -> page = Page.Leftover(left.session)
        }
        changed()
    }

    private fun reload() {
        tags = store.tags()
        sessions = store.sessions().filter { !it.isRunning }
        if (tags.none { it.id == choice.tag }) choice = choice.copy(tag = null)
        reloaded()
    }

    // choosing

    private fun load() = store.note("choice")?.let { runCatching { Json.decodeFromString<Choice>(it) }.getOrNull() } ?: Choice()

    fun choose(choice: Choice) {
        this.choice = choice.copy(timer = choice.timer.coerceIn(1, 999), work = choice.work.coerceIn(1, 999), rest = choice.rest.coerceIn(1, 999))
        store.setNote("choice", Json.encodeToString(this.choice))
    }

    fun addTag(name: String) {
        val tag = store.addTag(name, now()) ?: return
        reload()
        choose(choice.copy(tag = tag.id))
        people.syncSoon()
    }
    fun renameTag(id: String, name: String) { store.renameTag(id, name, now()); reload(); people.syncSoon() }
    fun deleteTag(id: String) { store.deleteTag(id, now()); reload(); people.syncSoon() }
    fun tagName(s: Session): String? = store.tagName(s.tagID)

    // a session

    open fun start() = begin(choice.plan)
    protected fun begin(plan: Plan) = record(keeper.start(plan, choice.tag), -1)

    private fun record(session: Session, slot: Int) {
        files.frames(session.id).mkdirs()
        lastSlot = slot
        refresh()
        under.clear()
        page = Page.Recording
        report(session)
        changed()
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
    open fun tick() {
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
        if (slot != null && slot > lastSlot) shot()?.let { jpeg ->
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

    open fun pauseOrResume() { if (keeper.current?.isPaused == true) keeper.resume() else keeper.pause(); refresh(); report(keeper.current); changed() }
    fun end() { keeper.end()?.let(::finish) }

    protected open fun finish(session: Session) {
        report(null)
        people.together.leave()
        reload()
        people.syncSoon()
        under.clear()
        page = Page.Finished(session)
        make(session.id)
        changed()
    }

    fun carryOn() { keeper.carryOn(); keeper.current?.let { record(it, files.lastSlot(it.id)) } }
    fun endLeftover() { keeper.endWhereItStopped()?.let(::finish) }

    // videos

    fun make(id: String) {
        videos[id] = Video.Making
        maker.execute {
            videos[id] = film(files.folder(id))
            if (videos[id] is Video.Ready && people.uploads.backsUp) people.send()
        }
    }

    fun video(id: String): Video? {
        videos[id]?.let { return it }
        if (!files.video(id).exists()) return Video.None
        return null // [look] finds out how long it is
    }
    fun look(id: String) { if (videos[id] == null && files.video(id).exists()) maker.execute { videos[id] = Video.Ready(seconds(files.video(id))) } }

    // history

    fun retag(s: Session, tag: String?) { store.save(s.copy(tagID = tag), now()); reload(); people.syncSoon() }
    /** A session deleted on another device: its pictures and video go here too.
        Goes by the folders that are there, never by a name the server made up. */
    private fun dropDeleted() {
        val deleted = store.deletedSessions()
        if (deleted.isEmpty()) return
        people.uploads.jobs.map { it.session }.filter { it in deleted }.forEach(people.uploads::cancel)
        // Behind a video that may be in the making.
        maker.execute { for (id in files.sessions()) if (id in deleted) { files.folder(id).deleteRecursively(); videos.remove(id) } }
    }
    fun delete(s: Session) {
        store.deleteSession(s.id, now())
        people.uploads.cancel(s.id)
        people.syncSoon()
        // Behind a video that may be in the making.
        maker.execute { files.folder(s.id).deleteRecursively(); videos.remove(s.id) }
        reload()
        (page as? Page.Day)?.let { p -> if (sessions.none { it.day == p.day.toString() }) back() }
    }
}
