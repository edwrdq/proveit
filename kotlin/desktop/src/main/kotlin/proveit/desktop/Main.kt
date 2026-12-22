package proveit.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.awt.Dimension
import java.awt.Toolkit
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import proveit.Period
import proveit.Session

fun main() {
    val files = Files.standard().apply { root.mkdirs() }
    // Two copies at once would both write the running session. The second one
    // asks the first to show itself, and leaves. The lock goes when the app does.
    val lock = RandomAccessFile(files.root.resolve("lock"), "rw").channel.tryLock()
    val show = files.root.resolve("show")
    if (lock == null) { show.createNewFile(); return }
    show.delete()
    val model = Model.open(files)
    followTheme()
    Runtime.getRuntime().addShutdownHook(Thread { model.lookAway() })

    application {
        val state = rememberWindowState(size = DpSize(1200.dp, 760.dp), position = WindowPosition(Alignment.Center))
        var raise by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                model.tick()
                if (show.exists()) { show.delete(); if (model.small) model.resize(); state.isMinimized = false; raise++ }
                delay(500)
            }
        }
        // Half a second would be late for a start together.
        if (model.page == Model.Page.Countdown) LaunchedEffect(Unit) { while (true) { model.startTogether(); delay(40) } }
        // The webcam and the screen are looked at only while the picture is on the start screen, or while filming.
        val recording = model.page == Model.Page.Recording
        val filming = recording && !model.face.paused
        LaunchedEffect(filming, model.page, state.isMinimized, model.choice.film) { model.look(state.isMinimized) }
        if (filming) DisposableEffect(Unit) { val awake = stayAwake(); onDispose { awake?.destroy() } }

        val icon = remember { BitmapPainter(Image.makeFromEncoded(Model::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
        val black = recording || model.page == Model.Page.Countdown
        // Closing the window while recording only makes it small, so nobody ends a session by accident.
        Window({ if (recording) model.resize() else exitApplication() }, state, visible = !model.small, title = "proveit", icon = icon, undecorated = true) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(800, 507) }
            LaunchedEffect(raise, model.small) { if (!model.small) { window.toFront(); window.requestFocus() } }
            LaunchedEffect(Unit) {
                val home = { model.page == Model.Page.Start }
                model.people.refresh(home)
                window.addWindowFocusListener(object : java.awt.event.WindowAdapter() { override fun windowGainedFocus(e: java.awt.event.WindowEvent) = model.people.refresh(home) })
            }
            LaunchedEffect(Unit) { model.timerDone = { if (!window.isActive) notify("done") } }
            CompositionLocalProvider(LocalStill provides remember { reducedMotion() }) {
                Box(Modifier.fillMaxSize()) {
                    Screen(model)
                    TopStrip(state, if (black) Palette.chalk else Palette.ink) { if (recording) model.resize() else exitApplication() }
                }
            }
        }
        if (model.small) {
            val place = remember {
                // The corner of the screen that the window was on, inside of any panel.
                val gc = java.awt.Window.getWindows().firstOrNull { it.isShowing }?.graphicsConfiguration ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
                val b = gc.bounds; val edge = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                WindowPosition((b.x + b.width - edge.right - 34 - 372).dp, (b.y + b.height - edge.bottom - 34 - 128).dp)
            }
            Window({ model.resize() }, rememberWindowState(position = place, size = DpSize(372.dp, 128.dp)), title = "proveit timer", icon = icon,
                undecorated = true, resizable = false, alwaysOnTop = true) {
                CompositionLocalProvider(LocalStill provides remember { reducedMotion() }) { WindowDraggableArea { CornerTimer(model.face, model) } }
            }
        }
    }
}

@Composable
private fun Screen(model: Model) {
    if (model.page == Model.Page.Start) model.people.news?.let { return NewsScreen(it.first, it.second) { model.people.news = null } }
    when (val page = model.page) {
        // Without a portal or GStreamer the screen cannot be filmed, and is not offered.
        Model.Page.Start -> StartScreen(model.choice, model.tags, model.preview, model, if (ScreenShare.works) Source.entries else listOf(Source.DESK))
        Model.Page.Recording -> RecordingScreen(model.face, model) { model.people.group?.let { VoiceWords(model.people, it, Palette.chalk) } }
        is Model.Page.Leftover -> LeftoverScreen(page.session.length, model.tagName(page.session), model::carryOn, model::endLeftover)
        is Model.Page.Finished -> Finished(model, page.session)
        Model.Page.Friends -> FriendsScreen(model)
        Model.Page.AddFriend -> AddFriendScreen(model)
        Model.Page.NewGroup -> NewGroupScreen(model)
        Model.Page.Settings -> SettingsScreen(model)
        is Model.Page.Someone -> SomeoneScreen(model, page.id)
        is Model.Page.Group -> GroupScreen(model, page.id)
        is Model.Page.Shared -> SharedScreen(model, page.id)
        is Model.Page.Audience -> AudienceScreen(model, page.session)
        is Model.Page.Report -> ReportScreen(model, page.user, page.share)
        is Model.Page.Together -> TogetherScreen(model, page.group)
        is Model.Page.Waiting -> WaitingScreen(model, page.group)
        Model.Page.Countdown -> CountdownScreen(model)
        Model.Page.History -> HistoryScreen(model.sessions, model.period, model.offset, model.files, object : HistoryActions {
            override fun show(period: Period, offset: Int) { model.period = period; model.offset = offset }
            override fun open(day: LocalDate) = model.open(day)
            override fun back() = model.home()
        })
        is Model.Page.Day -> {
            val sessions = model.sessions.filter { it.day == page.day.toString() }
            LaunchedEffect(page) { sessions.forEach { model.look(it.id) } }
            DayScreen(page.day, sessions, model.tags, model.files, object : DayActions {
                override fun tagName(s: Session) = model.tagName(s)
                override fun video(s: Session) = model.video(s.id)
                override fun share(s: Session) = model.copyVideo(s)
                override fun saveVideo(s: Session) = model.saveVideo(s)
                override fun retag(s: Session, tag: String?) = model.retag(s, tag)
                override fun delete(s: Session) = model.delete(s)
                override fun back() = model.backToHistory()
                override val send get() = if (model.people.signedIn) { s: Session -> model.go(Model.Page.Audience(s)) } else null
            })
        }
    }
}

@Composable
private fun Finished(model: Model, session: Session) {
    var playing by remember(session.id) { mutableStateOf(false) }
    var saved by remember(session.id) { mutableStateOf("save video") }
    var shared by remember(session.id) { mutableStateOf("share") }
    val video = model.video(session.id)
    val note = when (video) { Model.Video.Making -> "making video"; Model.Video.Failed -> "video failed"; else -> null }
    FinishedScreen(session.length, model.tagName(session), (video as? Model.Video.Ready)?.seconds, note, object : FinishedActions {
        override fun share() { shared = if (model.copyVideo(session)) "copied" else "not copied" }
        override fun saveVideo() { saved = if (model.saveVideo(session)) "saved" else "not saved" }
        override fun done() = model.history()
        override fun play() { playing = !playing }
        override val shareWord get() = shared
        override val saveWord get() = saved
        override val send get() = if (model.people.signedIn) { { model.go(Model.Page.Audience(session)) } } else null
    }) { Footage(picture(model.files.still(session.id), version = video), model.files.video(session.id), playing, { playing = false }, it) }
}

/** The top of the window: moves it, and has the three buttons of the design. */
@Composable
private fun WindowScope.TopStrip(state: WindowState, color: Color, close: () -> Unit) = Box(Modifier.fillMaxWidth().height(40.dp)) {
    fun resize() { state.placement = if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized }
    // Only watches the clicks: taking them would stop the window from being dragged.
    WindowDraggableArea(Modifier.pointerInput(Unit) {
        var last = 0L
        awaitEachGesture {
            val t = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial).uptimeMillis
            if (t - last < 350) { last = 0; resize() } else last = t
        }
    }) { Box(Modifier.fillMaxSize()) }
    Row(Modifier.align(Alignment.TopEnd).padding(end = 8.dp)) {
        val line = 1.6f
        Button("minimize", { state.isMinimized = true }) { drawLine(color, Offset(2f, 7f), Offset(12f, 7f), line) }
        Button("maximize", { resize() }) { drawRect(color, Offset(2.5f, 2.5f), Size(9f, 9f), style = Stroke(line)) }
        Button("close", close) { drawLine(color, Offset(2.5f, 2.5f), Offset(11.5f, 11.5f), line); drawLine(color, Offset(11.5f, 2.5f), Offset(2.5f, 11.5f), line) }
    }
}

@Composable
private fun Button(label: String, click: () -> Unit, draw: DrawScope.() -> Unit) = Press(label, click, Modifier.size(38.dp, 40.dp)) {
    Canvas(Modifier.align(Alignment.Center).size(14.dp)) { drawContext.transform.scale(density, density, Offset.Zero); draw() }
}

/** Keeps the computer from falling asleep, and ends by itself if the app is killed. null where there is no systemd. */
private fun stayAwake(): Process? = runCatching {
    ProcessBuilder("systemd-inhibit", "--what=idle", "--who=proveit", "--why=recording", "tail", "--pid=${ProcessHandle.current().pid()}", "-f", "/dev/null")
        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}.getOrNull()

private fun notify(words: String) { runCatching { ProcessBuilder("notify-send", "--app-name=proveit", words).start() } }

/** KDE and GNOME each have a switch that turns animations off. */
private fun reducedMotion(): Boolean {
    val kde = runCatching { File(System.getProperty("user.home"), ".config/kdeglobals").readText() }.getOrDefault("")
    if (Regex("(?m)^AnimationDurationFactor=0(\\.0*)?$").containsMatchIn(kde)) return true
    return runCatching { ProcessBuilder("gsettings", "get", "org.gnome.desktop.interface", "enable-animations").start().inputStream.bufferedReader().readText().trim() == "false" }.getOrDefault(false)
}
