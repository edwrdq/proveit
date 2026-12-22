package proveit.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import proveit.ui.Palette
import proveit.ui.Video
import androidx.compose.ui.graphics.toArgb

/** Runs on a phone or an emulator, with its real encoder and decoder. */
@RunWith(AndroidJUnit4::class)
class FilmTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = app.cacheDir.resolve("film").apply { deleteRecursively(); resolve("frames").mkdirs() }
    @After fun clean() { folder.deleteRecursively() }

    /** Red above, blue below, and a white bar that moves. */
    private fun film(count: Int, w: Int = 720, h: Int = 1280) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint()
        repeat(count) { i ->
            c.drawColor(Color.rgb(200, 30, 30)); p.color = Color.rgb(20, 60, 200); c.drawRect(0f, h / 2f, w.toFloat(), h.toFloat(), p)
            p.color = Color.WHITE; c.drawRect(w * i / count.toFloat(), h * .45f, w * i / count + 40f, h * .55f, p)
            folder.resolve("frames/%06d.jpg".format(i)).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
    }
    private fun near(what: String, want: Int, got: Int) {
        for ((name, shift) in listOf("red" to 16, "green" to 8, "blue" to 0)) assertTrue("$what: $name ${got shr shift and 255}, not ${want shr shift and 255}", abs((want shr shift and 255) - (got shr shift and 255)) < 22)
    }
    private fun frame(video: File, at: Long) = MediaMetadataRetriever().run { setDataSource(video.path); getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }

    @Test fun makesACheckedVideoAndOnlyThenDeletesTheFrames() {
        film(95)
        assertEquals(Video.Ready(3), Film.make(folder))
        assertFalse(folder.resolve("frames").exists())
        val video = folder.resolve("video.mp4")
        assertEquals(95, Film.count(video))
        val b = frame(video, 0)
        assertEquals(540 to 960, b.width to b.height)
        near("above", Color.rgb(200, 30, 30), b.getPixel(300, 100)); near("below", Color.rgb(20, 60, 200), b.getPixel(300, 800))
        val still = Film.read(folder.resolve("still.jpg"), 1440)!!
        assertEquals(1080 to 1440, still.width to still.height)
    }

    /** The encoder's last word comes at different moments, and was missed about once in 20 videos. */
    @Test fun finishesEveryTime() {
        repeat(40) { folder.resolve("frames").mkdirs(); film(1 + it % 3); assertTrue("video $it", Film.make(folder) is Video.Ready) }
    }

    @Test fun aBrokenFrameIsSkipped() {
        film(12)
        folder.resolve("frames/000003.jpg").writeBytes(ByteArray(0)); folder.resolve("frames/000007.jpg").writeText("not a picture")
        assertTrue(Film.make(folder) is Video.Ready)
        assertEquals(10, Film.count(folder.resolve("video.mp4")))
    }

    /** From a camera with another shape. */
    @Test fun aWideCameraIsCut() { film(5, 1280, 960); Film.make(folder); frame(folder.resolve("video.mp4"), 0).let { assertEquals(540 to 960, it.width to it.height) } }
    @Test fun noFramesMeansNoVideo() = assertEquals(Video.None, Film.make(folder))

    @Test fun aFailedVideoKeepsTheFrames() {
        film(6)
        folder.resolve("draft.mp4").mkdirs() // in the way
        assertEquals(Video.Failed, Film.make(folder))
        assertEquals(6, folder.resolve("frames").list()!!.size)
    }

    @Test fun theCardPlaysTheVideo() {
        film(60); Film.make(folder)
        for (shape in ShareCard.Shape.entries) {
            val card = ShareCard(5040.0, "chem", shape).video(folder.resolve("video.mp4"), folder)
            assertEquals(60, Film.count(card))
            val b = frame(card, 1_000_000)
            assertTrue(abs(b.width - 1080) < 16 && abs(b.height - shape.h) < 16)
            near("footage", Color.rgb(200, 30, 30), b.getPixel(540, 60)); near("below", Color.rgb(20, 60, 200), b.getPixel(540, shape.footage - 40))
            near("paper", Palette.chalk.toArgb(), b.getPixel(20, b.height - 20))
            folder.resolve("proveit.mp4").delete()
        }
    }
}
