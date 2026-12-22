package proveit.desktop

import proveit.ui.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import java.time.LocalDate
import java.time.ZoneId
import org.jetbrains.skia.Image
import proveit.Period
import proveit.Session
import proveit.Plan
import proveit.Tag

private object Nothing : StartActions, RecordingActions, FinishedActions {
    override fun choose(choice: Choice) {}
    override fun addTag(name: String) {}
    override fun renameTag(id: String, name: String) {}
    override fun deleteTag(id: String) {}
    override fun history() {}
    override fun friends() {}
    override fun start() {}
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
    init { loadType() }
    private fun draw(name: String, width: Int = 1200, height: Int = 760, screen: @Composable () -> Unit) {
        val scene = ImageComposeScene(width, height, Density(1f)) { CompositionLocalProvider(LocalStill provides true) { screen() } }
        val file = File(System.getProperty("pictures"), "$name.png").apply { parentFile.mkdirs() }
        try { scene.render(); Thread.sleep(400); file.writeBytes(scene.render(1).encodeToData()!!.bytes) } finally { scene.close() }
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
    @Test fun finished() = draw("finished") { FinishedScreen(5040.0, "chem", 34, null, Nothing) { Footage(picture("d_clip.png"), null, false, {}, it) } }
    @Test fun finishedLong() = draw("finished-long") { FinishedScreen(45240.0, "a rather long tag about the thesis", null, "making video", Nothing) { Footage(null, null, false, {}, it) } }

    // Thursday 24 September 2026 is not over yet. Wednesday and Saturday are empty.
    private val zone = ZoneId.of("UTC")
    private fun at(day: Int, hour: Int) = LocalDate.of(2026, 9, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun session(day: Int, minutes: Int, tag: String?) = at(day, 14).let { Session("s$day", tag, Plan.stopwatch, it, "2026-09-%02d".format(day), endedAt = it + minutes * 60_000L, lastSeenAt = it) }
    private val worked = listOf(session(7, 60, "0"), session(14, 125, "0"), session(15, 50, "1"), session(17, 190, "0"), session(18, 75, null), session(20, 84, "0"))
    private val files = Files(File(System.getProperty("pictures"), "sample")).also { f ->
        for ((s, name) in worked.zip(listOf("mon", "mon", "tue", "thu", "fri", "sun"))) File(System.getProperty("design"), "screens/images/d_$name.png").copyTo(f.still(s.id), overwrite = true)
        f.still("s20").delete() // made on another device
    }
    private object Looking : HistoryActions, DayActions {
        override fun show(period: Period, offset: Int) {}
        override fun open(day: LocalDate) {}
        override fun back() {}
        override fun tagName(s: Session) = if (s.tagID != null) "chem" else null
        override fun video(s: Session) = if (s.id == "s20") Video.None else Video.Ready(34)
        override fun share(s: Session) = true
        override fun saveVideo(s: Session) = true
        override fun retag(s: Session, tag: String?) {}
        override fun delete(s: Session) {}
    }
    @Test fun week() = draw("week") { HistoryScreen(worked, Period.WEEK, 0, files, Looking, at(20, 20), zone) }
    @Test fun month() = draw("month") { HistoryScreen(worked, Period.MONTH, 0, files, Looking, at(20, 20), zone) }
    @Test fun all() = draw("all") { HistoryScreen(worked, Period.ALL, 0, files, Looking, at(20, 20), zone) }
    @Test fun day() = draw("day") { DayScreen(LocalDate.of(2026, 9, 14), listOf(worked[1], worked[5]), tags, files, Looking) }
    @Test fun leftover() = draw("leftover") { LeftoverScreen(5040.0, "chem", {}, {}) }
    @Test fun startAlone() = draw("start-alone") { StartScreen(Choice(tag = "0"), tags, desk, Nothing, listOf(Source.DESK)) }
}
