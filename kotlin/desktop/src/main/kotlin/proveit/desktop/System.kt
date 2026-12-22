package proveit.desktop

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import java.io.File
import proveit.ui.Files
import proveit.ui.Type

/** What Linux and Windows do differently. Everything else in the app is the same. */
interface Computer {
    /** Where this computer keeps an app's files. */
    val data: File
    val videos: File
    val downloads: File

    /** ffmpeg inputs for the webcams, best first. One camera may have several, and not all give pictures. */
    fun cameras(): List<List<String>>
    /** Whether the screen can be filmed here. Not offered otherwise. */
    val filmsScreen: Boolean
    /** [token] and [keep]: the permission to film the same thing again, where a computer asks. */
    fun screen(token: () -> String?, keep: (String?) -> Unit): Eye

    /** Keeps the computer from falling asleep until it is closed. null where that is not possible. */
    fun stayAwake(): AutoCloseable?
    fun notify(words: String)
    fun browse(address: String)
    /** Whether animations are turned off on this computer. */
    fun reducedMotion(): Boolean
    /** Light or dark, as the computer is set, also when that changes while the app is open. */
    fun followTheme()
}

val windows = System.getProperty("os.name").startsWith("Windows")
val computer: Computer = if (windows) Windows else Linux

/** The one that came with the app, or else the computer's own. The Windows app brings it, because Windows has none. */
val ffmpeg: String by lazy {
    System.getProperty("compose.application.resources.dir")?.let { File(it, "ffmpeg.exe") }?.takeIf { it.exists() }?.path ?: "ffmpeg"
}

/** PROVEIT_HOME is for trying things out without touching the real sessions. */
fun standardFiles() = Files(System.getenv("PROVEIT_HOME")?.let(::File) ?: computer.data)

fun loadType() {
    Type.big = FontFamily(Font("SofiaSansExtraCondensed-ExtraBold.ttf", FontWeight.ExtraBold))
    Type.words = FontFamily(Font("SofiaSans-Bold.ttf", FontWeight.Bold), Font("SofiaSans-Medium.ttf", FontWeight.Medium))
}
