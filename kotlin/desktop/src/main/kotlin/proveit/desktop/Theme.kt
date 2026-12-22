package proveit.desktop

import proveit.ui.*
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.portal.Settings")
@Suppress("FunctionName") // the portal's own names
internal interface PortalSettings : DBusInterface {
    fun ReadOne(namespace: String, key: String): Variant<*>
    class SettingChanged(path: String, val namespace: String, val key: String, val value: Variant<*>) : DBusSignal(path, namespace, key, value)
}

/** Light or dark, as the desktop is set, also when that changes while the app is open. Light where nobody says. */
fun followTheme() = Thread({
    runCatching {
        val space = "org.freedesktop.appearance"; val key = "color-scheme"
        fun take(v: Any?) { Palette.dark = ((if (v is Variant<*>) v.value else v) as? Number)?.toInt() == 1 } // 1: prefers dark
        val bus = DBusConnectionBuilder.forSessionBus().withShared(false).build() // open as long as the app is
        bus.addSigHandler(PortalSettings.SettingChanged::class.java) { if (it.namespace == space && it.key == key) take(it.value) }
        take(bus.getRemoteObject("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", PortalSettings::class.java).ReadOne(space, key))
    }.onFailure { System.err.println("theme: ${it.message}") }
}, "theme").apply { isDaemon = true }.start()
