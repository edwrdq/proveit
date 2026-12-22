package proveit.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.skia.Image
import proveit.Plan
import proveit.Tag

private object Nothing : StartActions, RecordingActions, FinishedActions {
    override fun choose(choice: Choice) {}
    override fun newTag() {}
    override fun history() {}
    override fun start() {}
    override fun changeNumbers(mode: Plan.Mode) {}
    override fun pauseOrResume() {}
    override fun end() {}
    override fun resize() {}
    override fun share() {}
    override fun saveVideo() {}
    override fun done() {}
    override fun play() {}
}

/** Draws screens into build/pictures, to look at next to design/screens. */
class PicturesTest {
    private fun draw(name: String, width: Int = 1200, height: Int = 760, screen: @Composable () -> Unit) {
        val scene = ImageComposeScene(width, height, Density(1f)) { CompositionLocalProvider(LocalStill provides true) { screen() } }
        val file = File(System.getProperty("pictures"), "$name.png").apply { parentFile.mkdirs() }
        try { file.writeBytes(scene.render().encodeToData()!!.bytes) } finally { scene.close() }
        assertTrue(file.length() > 1000)
    }

    private fun picture(name: String) = Image.makeFromEncoded(File(System.getProperty("design"), "screens/images/$name").readBytes()).toComposeImageBitmap()
    private val desk = picture("d_cam.png")
    private val tags = listOf("chem", "compiler", "reading", "essay").mapIndexed { i, name -> Tag("$i", name, i.toLong()) }

    @Test fun start() = draw("start") { StartScreen(Choice(tag = "0"), tags, desk, Nothing) }
    @Test fun startWithoutCamera() = draw("start-timer") { StartScreen(Choice(Plan.Mode.TIMER, film = Source.SCREEN), tags, null, Nothing) }
    @Test fun startLarge() = draw("start-large", 1920, 1080) { StartScreen(Choice(Plan.Mode.POMODORO, "3"), tags + tags.map { it.copy("x" + it.id, it.name + " two") }, desk, Nothing) }
    @Test fun startSmall() = draw("start-small", 900, 600) { StartScreen(Choice(tag = "1"), tags, desk, Nothing) }

    private val face = Face("1", "24", "chem")
    @Test fun recording() = draw("recording") { RecordingScreen(face, Nothing) }
    @Test fun recordingLong() = draw("recording-long") { RecordingScreen(Face("12", "08", "a rather long tag about the thesis", paused = true), Nothing) }
    @Test fun corner() = draw("corner", 372, 128) { CornerTimer(face, Nothing) }
    @Test fun cornerLong() = draw("corner-long", 372, 128) { CornerTimer(Face("12", "44", null, paused = true), Nothing) }
    @Test fun finished() = draw("finished") { FinishedScreen(5040.0, "chem", picture("d_clip.png"), 34, Nothing) }
    @Test fun finishedLong() = draw("finished-long") { FinishedScreen(45240.0, "a rather long tag about the thesis", null, null, Nothing) }
}
