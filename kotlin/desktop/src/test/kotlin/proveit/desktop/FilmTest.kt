package proveit.desktop

import proveit.ui.*
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class FilmTest {
    private val folder: File = Files.createTempDirectory("proveit-film").toFile()
    @AfterTest fun clean() { folder.deleteRecursively() }

    private fun film(count: Int, w: Int = 1280, h: Int = 720) {
        val dir = folder.resolve("frames").apply { mkdirs() }
        for (i in 0 until count) {
            val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply { color = Color(255 * i / count, 128, 51); fillRect(0, 0, w, h); dispose() }
            // Slot numbers with a gap, as after the computer was asleep.
            ImageIO.write(image, "jpg", dir.resolve("%06d.jpg".format(if (i < 30) i else i + 500)))
        }
    }

    @Test fun makesACheckedVideoAndOnlyThenDeletesTheFrames() {
        film(60)
        assertEquals(Film.Result.READY, Film().make(folder))
        assertEquals(60, Film().count(folder.resolve("video.mp4")))
        assertEquals(setOf("video.mp4", "still.jpg"), folder.list()!!.toSet())
        val still = Film.read(folder.resolve("still.jpg"))!!
        assertEquals(1600 to 640, still.width to still.height)
        val left = Color(still.getRGB(5, 300)).red; val right = Color(still.getRGB(1595, 300)).red
        assertTrue(left < 40 && right > 215, "$left $right") // earliest on the left, and no black edge
        val info = ProcessBuilder(ffmpeg, "-hide_banner", "-i", folder.resolve("video.mp4").path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        for (part in listOf("h264 (High)", "yuv420p(tv, bt709", "960x540", "Duration: 00:00:02.00")) assertTrue(part in info, info)
        assertEquals(2, Film().seconds(folder.resolve("video.mp4")))
    }

    @Test fun aBrokenFrameIsSkipped() {
        film(5)
        folder.resolve("frames/000001.jpg").writeText("nonsense")
        folder.resolve("frames/000003.jpg").apply { writeBytes(readBytes().take(40).toByteArray()) }
        assertEquals(Film.Result.READY, Film().make(folder))
        assertEquals(3, Film().count(folder.resolve("video.mp4")))
    }

    @Test fun oddSizesWork() {
        film(3, 641, 479)
        assertEquals(Film.Result.READY, Film().make(folder))
    }

    @Test fun noFramesMeansNoVideo() = assertEquals(Film.Result.NOTHING_FILMED, Film().make(folder))

    @Test fun aFailedVideoKeepsTheFrames() {
        film(3)
        assertEquals(Film.Result.FAILED, Film("no-such-program").make(folder))
        assertEquals(Film.Result.FAILED, Film("false").make(folder)) // starts, and gives up
        assertEquals(3, folder.resolve("frames").list()!!.size)
        assertFalse(folder.resolve("video.mp4").exists())
    }
}
