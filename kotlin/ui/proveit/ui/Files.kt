package proveit.ui

import java.io.File

/**
 * Where everything is kept on this device. The folders are laid out as on the iPhone:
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
    /** Every session that has a folder. */
    fun sessions() = root.resolve("sessions").list().orEmpty().toList()
    fun lastSlot(id: String) = frames(id).list().orEmpty().filter { it.endsWith(".jpg") }.mapNotNull { it.removeSuffix(".jpg").toIntOrNull() }.maxOrNull() ?: -1

    /** Written next to its place and then moved there, so a crash never leaves half a picture. */
    fun saveFrame(id: String, slot: Int, jpeg: ByteArray) {
        val draft = frames(id).apply { mkdirs() }.resolve("draft")
        draft.writeBytes(jpeg)
        check(draft.renameTo(frames(id).resolve("%06d.jpg".format(slot)))) { "cannot save a frame" }
    }
}
