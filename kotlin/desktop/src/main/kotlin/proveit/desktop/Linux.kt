package proveit.desktop

import java.io.File
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import proveit.ui.Palette

@DBusInterfaceName("org.freedesktop.portal.Settings")
@Suppress("FunctionName") // the portal's own names
internal interface PortalSettings : DBusInterface {
    fun ReadOne(namespace: String, key: String): Variant<*>
    class SettingChanged(path: String, val namespace: String, val key: String, val value: Variant<*>) : DBusSignal(path, namespace, key, value)
}

object Linux : Computer {
    private val home: String = System.getProperty("user.home")
    override val data get() = File(System.getenv("XDG_DATA_HOME")?.ifEmpty { null } ?: "$home/.local/share", "proveit")
    override val videos get() = folder("VIDEOS", "Videos")
    override val downloads get() = folder("DOWNLOAD", "Downloads")
    private fun folder(kind: String, usual: String) = File(says("xdg-user-dir", kind)?.ifEmpty { null } ?: "$home/$usual")

    /** What a program prints, or null if there is no such program. */
    private fun says(vararg program: String) = runCatching { ProcessBuilder(*program).start().inputStream.bufferedReader().readText().trim() }.getOrNull()

    override fun cameras() = File("/dev").list().orEmpty().filter { it.matches(Regex("video\\d+")) }.sortedBy { it.drop(5).toInt() }
        .map { listOf("-f", "v4l2", "-video_size", "1280x720", "-i", "/dev/$it") }

    // Without a portal or GStreamer the screen cannot be filmed.
    override val filmsScreen get() = ScreenShare.works
    override fun screen(token: () -> String?, keep: (String?) -> Unit) = ScreenShare(token, keep)

    /** Ends by itself if the app is killed. null where there is no systemd. */
    override fun stayAwake() = runCatching {
        val p = ProcessBuilder("systemd-inhibit", "--what=idle", "--who=proveit", "--why=recording", "tail", "--pid=${ProcessHandle.current().pid()}", "-f", "/dev/null")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        AutoCloseable { p.destroy() }
    }.getOrNull()

    override fun notify(words: String) { runCatching { ProcessBuilder("notify-send", "--app-name=proveit", words).start() } }
    override fun browse(address: String) { runCatching { ProcessBuilder("xdg-open", address).start() } }

    /** KDE and GNOME each have a switch that turns animations off. */
    override fun reducedMotion(): Boolean {
        val kde = runCatching { File(home, ".config/kdeglobals").readText() }.getOrDefault("")
        if (Regex("(?m)^AnimationDurationFactor=0(\\.0*)?$").containsMatchIn(kde)) return true
        return says("gsettings", "get", "org.gnome.desktop.interface", "enable-animations") == "false"
    }

    /** Light where nobody says. */
    override fun followTheme() = Thread({
        runCatching {
            val space = "org.freedesktop.appearance"; val key = "color-scheme"
            fun take(v: Any?) { Palette.dark = ((if (v is Variant<*>) v.value else v) as? Number)?.toInt() == 1 } // 1: prefers dark
            val bus = DBusConnectionBuilder.forSessionBus().withShared(false).build() // open as long as the app is
            bus.addSigHandler(PortalSettings.SettingChanged::class.java) { if (it.namespace == space && it.key == key) take(it.value) }
            take(bus.getRemoteObject("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", PortalSettings::class.java).ReadOne(space, key))
        }.onFailure { System.err.println("theme: ${it.message}") }
    }, "theme").apply { isDaemon = true }.start()
}
