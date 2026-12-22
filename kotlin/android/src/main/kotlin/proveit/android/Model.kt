package proveit.android

import android.Manifest.permission.CAMERA
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import proveit.*
import proveit.ui.*

/** What only a phone can do. */
class Model(val app: App, files: Files, store: Store, now: () -> Long = System::currentTimeMillis) : SharedModel(files, store, Talk(app), now) {
    val camera = Camera(app)
    /** The screen, while there is one. It asks for permissions and opens other apps. */
    @Volatile var activity: MainActivity? = null
    /** On screen. Not true for a moment longer than somebody looks at it. */
    @Volatile var front = false
        private set
    private var ready = false

    var reminder by mutableStateOf(store.note("reminder")?.let { runCatching { Json.decodeFromString<Reminder>(it) }.getOrNull() } ?: Reminder())
        private set

    init { launch(); ready = true; reloaded(); changed(); timerDone = { if (!front) Notices.done(app, (page as? Page.Finished)?.let { tagName(it.session) }) } }

    override fun film(folder: File) = Film.make(folder)
    override fun seconds(video: File) = Film.seconds(video)
    override fun shot() = if (front) camera.shot() else null

    /** The notification follows the session. */
    public override fun changed() { if (ready) Notices.show(app, current, current?.let(::tagName), now()) }

    /** Sits down in a group's room. Asks first, so that nothing stands in the way when it starts. Waits for the server. */
    fun sitDown(group: String) {
        activity?.run { askAndWait(CAMERA); if (Build.VERSION.SDK_INT >= 33) askAndWait(POST_NOTIFICATIONS) }
        join(group)
    }

    // starting

    override fun start() { val screen = activity ?: return; screen.later { askToFilm(); begin(choice.plan) } }

    /** Everything a session may ask for, before the clock runs. No to any of it is fine: then there is no video, or no time on the lock screen. */
    suspend fun askToFilm() {
        val screen = activity ?: return
        screen.ask(CAMERA)
        if (Build.VERSION.SDK_INT >= 33) screen.ask(POST_NOTIFICATIONS)
    }

    /** For pictures. */
    fun show(page: Page, face: Face? = null) { this.page = page; if (face != null) this.face = face }

    // coming and going

    /** Somebody came back to the app, or left it. */
    fun front(on: Boolean) {
        front = on
        if (on) {
            unsaid = false
            Notices.clear(app)
            tick()
            changed()
            reloaded()
            people.refresh { page == Page.Start }
        } else if (page == Page.Recording) current?.let { tick() }
    }

    /** False while nothing has to move: the clock is worked out from when it started. */
    val busy get() = front || people.together.room != null

    /** A timer that ran out while the app was gone: found when this was made, and not announced yet. */
    private var unsaid = page is Page.Finished

    /** The alarm for the end of a timer. */
    fun alarm() { if (unsaid) { unsaid = false; if (!front) timerDone() }; tick(); if (page is Page.Leftover) current?.timerEnd?.let { if (it <= now()) endLeftoverTimer() } }
    private fun endLeftoverTimer() { carryOn(); tick() }

    /** What the back gesture does. False: leave it to Android, which closes the app. */
    fun goBack(): Boolean {
        when (page) {
            Page.Start -> return false
            // A session goes on. Ending it takes holding `end`.
            Page.Recording, is Page.Leftover -> activity?.moveTaskToBack(true)
            is Page.Finished -> history()
            is Page.Waiting, Page.Countdown -> leaveRoom()
            else -> back()
        }
        return true
    }

    // reminders

    fun remind(new: Reminder) {
        reminder = new
        store.setNote("reminder", Json.encodeToString(new))
        reloaded()
    }
    /** Only the next one is set, again after every change and after each one. */
    public override fun reloaded() {
        if (!ready) return
        val worked = sessions.map { it.day }.toSet() + listOfNotNull(current?.day)
        Notices.remindAt(app, reminder.next(1, now(), worked, ZoneId.systemDefault()).firstOrNull()?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli())
    }
    fun remindNow() {
        val today = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        if (reminder.weekdays.isNotEmpty() && current == null && sessions.none { it.day == today }) Notices.remind(app)
        reloaded()
    }

    // links

    private var code = ""
    val hasCode get() = code.isNotEmpty()
    /** The code from a link, once. */
    fun takeCode() = code.also { code = "" }
    /** proveit://add/CODE and proveit://join/CODE, from the page behind a link. */
    fun opened(link: Uri) {
        if (link.scheme != "proveit" || page is Page.Recording || page is Page.Finished || page is Page.Leftover || page is Page.Waiting || page == Page.Countdown) return
        code = link.lastPathSegment.orEmpty().filter { it in 'a'..'z' || it in '0'..'9' }.take(40)
        home(); friends()
        if (people.signedIn) go(if (link.host == "join") Page.NewGroup else Page.AddFriend)
    }

    // giving things to other apps

    fun web(page: String) { people.address?.let { open(Intent(Intent.ACTION_VIEW, "$it/$page".toUri())) } }
    fun open(what: Intent) { activity?.let { runCatching { it.startActivity(what) } } }
    fun shareText(text: String) = open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    fun shareFile(file: File, type: String) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri) // so that the share sheet can show it
        open(Intent.createChooser(send, null))
    }
    /** A fresh folder for something to share. What was shared before goes, once it is a day old. */
    fun shareFolder(): File {
        val all = app.cacheDir.resolve("share")
        all.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.deleteRecursively() }
        return all.resolve(newID()).apply { mkdirs() }
    }
    /** Friends may know from now on, also of the session that is running. */
    fun tellWorking() { current?.let { people.account.report(it, tagName(it)) } }

    fun export() { val file = shareFolder().resolve("proveit-export.json"); people.account.export(file); shareFile(file, "application/json") }

    /** Copies a video to where the gallery looks. Gives back the word that says how it went. */
    fun saveVideo(s: Session) = save(s.startedAt, tagName(s)) { files.video(s.id) }
    /** Somebody's video, because they were asked for it. Waits for the server. */
    fun saveVideo(share: Feed.Share): String {
        val copy = shareFolder().resolve("video.mp4")
        try { return save(share.startedAt.toLong(), share.by.username) { Server.fetch(people.account.links(share.id).video, copy); copy } } finally { copy.parentFile?.deleteRecursively() }
    }

    private fun save(startedAt: Long, name: String?, video: () -> File): String {
        if (Build.VERSION.SDK_INT < 29 && activity?.askAndWait(WRITE_EXTERNAL_STORAGE) != true) return "allow storage in settings"
        val file = video()
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm").format(Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()))
        val title = listOfNotNull("proveit", time, name?.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "-")).joinToString(" ") + ".mp4"
        val about = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, title)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/proveit"); put(MediaStore.Video.Media.IS_PENDING, 1) }
            else @Suppress("DEPRECATION") put(MediaStore.Video.Media.DATA, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).resolve("proveit").apply { mkdirs() }.resolve(title).path)
        }
        val gallery = app.contentResolver
        val place = gallery.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, about) ?: return "not saved"
        return runCatching {
            gallery.openOutputStream(place)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= 29) gallery.update(place, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            "saved"
        }.getOrElse { gallery.delete(place, null, null); "not saved" }
    }
}
