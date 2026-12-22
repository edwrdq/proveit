package proveit.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Desktop
import java.awt.SystemTray
import java.awt.TrayIcon
import java.io.File
import java.net.URI
import javax.imageio.ImageIO
import proveit.ui.Palette

/** Windows, through its own C functions. JNA calls them without any C of ours, much like cgo's `syscall` way in Go. */
object Windows : Computer {
    @Suppress("FunctionName") // Windows' own name
    private interface Settings : StdCallLibrary { fun SystemParametersInfoW(action: Int, param: Int, value: IntByReference, flags: Int): Boolean }

    // Not "proveit": the installer puts the program itself in a folder with that name, next to this one.
    override val data get() = File(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local"), "io.github.edwrdq.proveit")
    override val videos get() = File(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Videos))
    override val downloads get() = File(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Downloads))

    override fun cameras(): List<List<String>> {
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-list_devices", "true", "-f", "dshow", "-i", "dummy").redirectErrorStream(true).start()
        return devices(p.inputStream.bufferedReader().readText()).flatMap { listOf(
            listOf("-f", "dshow", "-video_size", "1280x720", "-i", "video=$it"),
            listOf("-f", "dshow", "-i", "video=$it"), // a camera without that size
        ) }
    }

    /**
     * Finds the webcams in ffmpeg's list. Each has a name for people and a unique
     * one below it, which is used here: two cameras can have the same first name.
     * Real cameras (pnp) come before those that programs such as OBS pretend to be.
     */
    internal fun devices(list: String): List<String> =
        Regex("\"[^\"\\n]*\" \\([^)\\n]*video[^)\\n]*\\)[^\"]*Alternative name \"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.sortedBy { "_pnp_" !in it }.toList()

    override val filmsScreen = true
    /** Windows does not ask, so this films the whole screen that the app's window is on. The start screen shows it before anything is kept. */
    override fun screen(token: () -> String?, keep: (String?) -> Unit) = object : Eye {
        override val quiet = true
        override fun open(again: Boolean): List<List<String>> {
            val window = java.awt.Window.getWindows().firstOrNull { it.isShowing }?.let { WinDef.HWND(Native.getWindowPointer(it)) }
            val screen = User32.INSTANCE.MonitorFromWindow(window, WinUser.MONITOR_DEFAULTTOPRIMARY)
            val info = WinUser.MONITORINFO().also { User32.INSTANCE.GetMonitorInfo(screen, it) }
            val r = info.rcMonitor
            return grabs(Pointer.nativeValue(screen.pointer), r.left, r.top, r.right - r.left, r.bottom - r.top)
        }
    }

    /** First the way for Windows 10 and later, then the old one. */
    internal fun grabs(screen: Long, x: Int, y: Int, w: Int, h: Int): List<List<String>> {
        fun program(input: List<String>, first: String = "") = listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin") + input +
            listOf("-vf", first + "scale=w='min(1920,iw)':h='min(1920,ih)':force_original_aspect_ratio=decrease", "-c:v", "mjpeg", "-q:v", "4", "-pix_fmt", "yuvj420p", "-f", "mjpeg", "-")
        return listOf(
            program(listOf("-f", "lavfi", "-i", "gfxcapture=hmonitor=$screen:max_framerate=5"), "hwdownload,format=bgra,"),
            program(listOf("-f", "gdigrab", "-framerate", "5", "-offset_x", "$x", "-offset_y", "$y", "-video_size", "${w}x$h", "-i", "desktop")),
        )
    }

    /** Belongs to the thread that asks, so both calls have to come from the same one: the window's. */
    override fun stayAwake(): AutoCloseable {
        fun say(flags: Int) = Kernel32.INSTANCE.SetThreadExecutionState(WinBase.ES_CONTINUOUS or flags)
        say(WinBase.ES_SYSTEM_REQUIRED or WinBase.ES_DISPLAY_REQUIRED)
        return AutoCloseable { say(0) }
    }

    /** Windows only shows words that come from an icon near the clock, so there is one for a moment. */
    override fun notify(words: String) {
        if (!SystemTray.isSupported()) return
        runCatching {
            val tray = SystemTray.getSystemTray()
            val icon = TrayIcon(ImageIO.read(Windows::class.java.getResource("/icon.png")), "proveit").apply { isImageAutoSize = true }
            tray.add(icon)
            icon.displayMessage(words, "proveit", TrayIcon.MessageType.NONE)
            Thread { Thread.sleep(10_000); tray.remove(icon) }.apply { isDaemon = true }.start()
        }
    }

    override fun browse(address: String) { runCatching { Desktop.getDesktop().browse(URI(address)) } }

    override fun reducedMotion(): Boolean = runCatching {
        val on = IntByReference(1)
        Native.load("user32", Settings::class.java).SystemParametersInfoW(0x1042, 0, on, 0) // SPI_GETCLIENTAREAANIMATION
        on.value == 0
    }.getOrDefault(false)

    override fun followTheme() {
        fun look() { Palette.dark = runCatching { Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme") == 0 }.getOrDefault(false) }
        look() // before the first window, so that it does not flash
        Thread({ while (true) { Thread.sleep(2000); look() } }, "theme").apply { isDaemon = true }.start()
    }
}
