package proveit.desktop

import proveit.ui.*
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

// The parts of the desktop's portal that are used here. The names are the portal's.
// MutableMap, because Kotlin would turn Map into a Java type that dbus-java cannot read.

private const val PORTAL = "org.freedesktop.portal.Desktop"

@DBusInterfaceName("org.freedesktop.portal.ScreenCast")
@Suppress("FunctionName")
internal interface ScreenCast : DBusInterface {
    fun CreateSession(options: MutableMap<String, Variant<*>>): DBusPath
    fun SelectSources(session: DBusPath, options: MutableMap<String, Variant<*>>): DBusPath
    fun Start(session: DBusPath, window: String, options: MutableMap<String, Variant<*>>): DBusPath
}

@DBusInterfaceName("org.freedesktop.portal.Request")
internal interface Request : DBusInterface {
    class Response(path: String, val code: UInt32, val results: MutableMap<String, Variant<*>>) : DBusSignal(path, code, results)
}

@DBusInterfaceName("org.freedesktop.portal.Session")
@Suppress("FunctionName")
internal interface PortalSession : DBusInterface {
    fun Close()
    class Closed(path: String, val details: MutableMap<String, Variant<*>>) : DBusSignal(path, details)
}

/**
 * The screen, or one window. On Wayland an app cannot just look: it asks the
 * desktop, which shows its own dialog, and gets a PipeWire stream of only what
 * was picked. GStreamer turns that into pictures.
 *
 * [token] holds the desktop's permission to use the same choice next time
 * without asking. The desktop gives a new one each time.
 */
class ScreenShare(private val token: () -> String?, private val keep: (String?) -> Unit) : Eye {
    private var bus: DBusConnection? = null
    private var session: DBusPath? = null
    @Volatile private var closed = false

    /** null when it was refused, or stopped from the desktop's own button: do not ask again. */
    override fun open(again: Boolean): List<List<String>>? {
        if (!again) closed = false
        if (closed) return null
        val node = runCatching { ask() }.onFailure { System.err.println("screen: $it") }.getOrNull()
        if (node == null) { close(); return null }
        // A still screen sends nothing new, so the last picture is repeated (keepalive-time, in milliseconds).
        return listOf(("gst-launch-1.0 -q pipewiresrc path=$node keepalive-time=500 do-timestamp=true ! videorate ! video/x-raw,framerate=5/1 ! videoconvert ! videoscale ! " +
            "video/x-raw,width=[1,1920],height=[1,1920],pixel-aspect-ratio=1/1 ! jpegenc quality=85 ! fdsink fd=1").split(" "))
    }

    private fun ask(): Long? {
        val bus = DBusConnectionBuilder.forSessionBus().withShared(false).build().also { this.bus = it }
        val portal = bus.getRemoteObject(PORTAL, "/org/freedesktop/portal/desktop", ScreenCast::class.java)
        val me = bus.uniqueName.removePrefix(":").replace('.', '_')
        // The portal answers each question with a signal, on a path that is known before asking.
        val answers = java.util.concurrent.ConcurrentHashMap<String, CompletableFuture<Request.Response>>()
        bus.addSigHandler(Request.Response::class.java) { answers[it.path]?.complete(it) }
        bus.addSigHandler(PortalSession.Closed::class.java) { if (it.path == session?.path) closed = true }
        fun answer(call: (MutableMap<String, Variant<*>>) -> Unit): Map<String, Variant<*>>? {
            val name = "proveit" + proveit.newID()
            val coming = CompletableFuture<Request.Response>()
            answers["/org/freedesktop/portal/desktop/request/$me/$name"] = coming
            call(mutableMapOf("handle_token" to Variant(name)))
            val got = coming.get(5, TimeUnit.MINUTES) // somebody may take a while to pick
            return if (got.code.toInt() == 0) got.results else null
        }
        val made = answer { it["session_handle_token"] = Variant("proveit" + proveit.newID()); portal.CreateSession(it) } ?: return null
        val session = DBusPath(made.getValue("session_handle").value.toString()).also { this.session = it }
        answer {
            it["types"] = Variant(UInt32(3)) // a screen or a window
            it["cursor_mode"] = Variant(UInt32(2)) // drawn into the picture
            it["persist_mode"] = Variant(UInt32(2)) // until it is taken back
            token()?.let { t -> it["restore_token"] = Variant(t) }
            portal.SelectSources(session, it)
        } ?: return null
        val started = answer { portal.Start(session, "", it) } ?: return null
        keep(started["restore_token"]?.value?.toString())
        return firstNode(started["streams"]?.value)
    }

    override fun close() {
        runCatching { session?.let { bus?.getRemoteObject(PORTAL, it.path, PortalSession::class.java)?.Close() } }
        runCatching { bus?.close() }
        bus = null; session = null
    }

    companion object {
        /** streams is a list of (node, properties). */
        internal fun firstNode(streams: Any?): Long? = when (val one = (streams as? List<*>)?.firstOrNull() ?: (streams as? Array<*>)?.firstOrNull()) {
            is Array<*> -> (one.firstOrNull() as? Number)?.toLong()
            is List<*> -> (one.firstOrNull() as? Number)?.toLong()
            is org.freedesktop.dbus.Struct -> (one.parameters.firstOrNull() as? Number)?.toLong()
            else -> null
        }

        /** Whether this computer has what it takes. */
        val works: Boolean by lazy {
            System.getenv("DBUS_SESSION_BUS_ADDRESS") != null && System.getenv("PATH").orEmpty().split(":").any { File(it, "gst-launch-1.0").canExecute() } &&
                runCatching { ProcessBuilder("gst-inspect-1.0", "--exists", "pipewiresrc").start().waitFor() == 0 }.getOrDefault(false)
        }
    }
}
