package proveit.desktop

import java.io.File

/**
 * Where everything is kept on this computer. The folders are laid out as on the iPhone:
 *
 *     proveit.db
 *     sessions/<id>/frames/000012.jpg   named by 5 second slot, so gaps are visible
 *     sessions/<id>/video.mp4
 *     sessions/<id>/still.jpg
 */
class Files(val root: File) {
    val database get() = root.resolve("proveit.db")
    fun folder(id: String) = root.resolve("sessions/$id")
    fun frames(id: String) = folder(id).resolve("frames")
    fun video(id: String) = folder(id).resolve("video.mp4")
    fun still(id: String) = folder(id).resolve("still.jpg")
    fun lastSlot(id: String) = frames(id).list().orEmpty().filter { it.endsWith(".jpg") }.mapNotNull { it.removeSuffix(".jpg").toIntOrNull() }.maxOrNull() ?: -1

    /** Written next to its place and then moved there, so a crash never leaves half a picture. */
    fun saveFrame(id: String, slot: Int, jpeg: ByteArray) {
        val draft = frames(id).apply { mkdirs() }.resolve("draft")
        draft.writeBytes(jpeg)
        check(draft.renameTo(frames(id).resolve("%06d.jpg".format(slot)))) { "cannot save a frame" }
    }

    companion object {
        fun standard(): Files {
            val set = System.getenv("PROVEIT_HOME") // for trying things out without touching the real sessions
            val data = System.getenv("XDG_DATA_HOME")?.ifEmpty { null } ?: (System.getProperty("user.home") + "/.local/share")
            return Files(if (set != null) File(set) else File(data, "proveit"))
        }
    }
}
