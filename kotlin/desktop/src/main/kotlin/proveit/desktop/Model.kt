package proveit.desktop

import androidx.compose.runtime.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import proveit.*
import proveit.ui.*

/** What only a computer can do: a webcam or the screen to film, a corner timer, files and a clipboard. */
class Model(
    files: Files,
    store: Store,
    webcam: Eye = Webcam(),
    screen: Eye = ScreenShare({ store.note("screen") }, { store.setNote("screen", it) }),
    private val film: Film = Film(),
    now: () -> Long = System::currentTimeMillis,
) : SharedModel(files, store, Microphone(), now), StartActions, RecordingActions {
    /** The corner timer instead of the window. */
    var small by mutableStateOf(false); private set

    private val desk = Lens(webcam)
    // Saying no to the desktop's question goes back to the webcam. During a session it only stops the filming.
    @Volatile private var screenRefused = false
    private val screen = Lens(screen) { screenRefused = true }
    private val lens get() = if (choice.film == Source.SCREEN) screen else desk
    /** What would be filmed now, for the start screen. */
    val preview get() = lens.picture

    init { launch() }

    /** Opens what is picked while it is needed, and nothing else. */
    fun look(minimized: Boolean) {
        val previewing = page == Page.Start && !minimized
        // The screen stays open in a pause, or the desktop might ask again after it.
        val wanted = previewing || (page == Page.Recording && (!face.paused || choice.film == Source.SCREEN))
        (if (lens === desk) screen else desk).off()
        if (wanted) lens.on(previewing) else lens.off()
    }
    fun lookAway() { desk.off(); screen.off() }

    override fun shot() = lens.shot()
    override fun film(folder: File) = when (film.make(folder)) {
        Film.Result.READY -> Video.Ready(film.seconds(folder.resolve("video.mp4")))
        Film.Result.NOTHING_FILMED -> Video.None
        Film.Result.FAILED -> Video.Failed
    }
    override fun seconds(video: File) = film.seconds(video)

    override fun tick() {
        if (screenRefused) { screenRefused = false; if (page == Page.Start) choose(choice.copy(film = Source.DESK)) }
        super.tick()
    }
    override fun resize() { small = !small && page == Page.Recording }
    override fun finish(session: Session) { small = false; super.finish(session) }

    fun web(page: String) { people.address?.let { runCatching { ProcessBuilder("xdg-open", "$it/$page").start() } } }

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
