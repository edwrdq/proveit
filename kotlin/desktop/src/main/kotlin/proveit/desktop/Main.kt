package proveit.desktop

import proveit.ui.*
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
import java.io.RandomAccessFile
import java.time.LocalDate
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import proveit.Period
import proveit.Session

fun main() {
    val files = standardFiles().apply { root.mkdirs() }
    // Two copies at once would both write the running session. The second one
    // asks the first to show itself, and leaves. The lock goes when the app does.
    val lock = RandomAccessFile(files.root.resolve("lock"), "rw").channel.tryLock()
    val show = files.root.resolve("show")
    if (lock == null) { show.createNewFile(); return }
    show.delete()
    val model = Model.open(files)
    loadType()
    computer.followTheme()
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
        if (model.page == Page.Countdown) LaunchedEffect(Unit) { while (true) { model.startTogether(); delay(40) } }
        // The webcam and the screen are looked at only while the picture is on the start screen, or while filming.
        val recording = model.page == Page.Recording
        val filming = recording && !model.face.paused
        LaunchedEffect(filming, model.page, state.isMinimized, model.choice.film) { model.look(state.isMinimized) }
        if (filming) DisposableEffect(Unit) { val awake = computer.stayAwake(); onDispose { awake?.close() } }

        val icon = remember { BitmapPainter(Image.makeFromEncoded(Model::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
        val black = recording || model.page == Page.Countdown
        // Closing the window while recording only makes it small, so nobody ends a session by accident.
        Window({ if (recording) model.resize() else exitApplication() }, state, visible = !model.small, title = "proveit", icon = icon, undecorated = true) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(800, 507) }
            // A window without Windows' own frame would grow over the taskbar.
            if (windows) LaunchedEffect(state.position) {
                val gc = window.graphicsConfiguration; val edge = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                window.maximizedBounds = java.awt.Rectangle(edge.left, edge.top, gc.bounds.width - edge.left - edge.right, gc.bounds.height - edge.top - edge.bottom)
            }
            LaunchedEffect(raise, model.small) { if (!model.small) { window.toFront(); window.requestFocus() } }
            LaunchedEffect(Unit) {
                val home = { model.page == Page.Start }
                model.people.refresh(home)
                window.addWindowFocusListener(object : java.awt.event.WindowAdapter() { override fun windowGainedFocus(e: java.awt.event.WindowEvent) = model.people.refresh(home) })
            }
            LaunchedEffect(Unit) { model.timerDone = { if (!window.isActive) computer.notify("done") } }
            CompositionLocalProvider(LocalStill provides remember { computer.reducedMotion() }) {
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
                CompositionLocalProvider(LocalStill provides remember { computer.reducedMotion() }) { WindowDraggableArea { CornerTimer(model.face, model) } }
            }
        }
    }
}

@Composable
private fun Screen(model: Model) {
    if (model.page == Page.Start) model.people.news?.let { return NewsScreen(it.first, it.second) { model.people.news = null } }
    when (val page = model.page) {
        Page.Start -> StartScreen(model.choice, model.tags, model.preview, model, if (computer.filmsScreen) Source.entries else listOf(Source.DESK))
        Page.Recording -> RecordingScreen(model.face, model) { model.people.group?.let { VoiceWords(model.people, it, Palette.chalk) } }
        is Page.Leftover -> LeftoverScreen(page.session.length, model.tagName(page.session), model::carryOn, model::endLeftover)
        is Page.Finished -> Finished(model, page.session)
        Page.Friends -> FriendsScreen(model)
        Page.AddFriend -> AddFriendScreen(model)
        Page.NewGroup -> NewGroupScreen(model)
        Page.Settings -> SettingsScreen(model)
        is Page.Someone -> SomeoneScreen(model, page.id)
        is Page.Group -> GroupScreen(model, page.id)
        is Page.Shared -> SharedScreen(model, page.id)
        is Page.Audience -> AudienceScreen(model, page.session)
        is Page.Report -> ReportScreen(model, page.user, page.share)
        is Page.Together -> TogetherScreen(model, page.group)
        is Page.Waiting -> WaitingScreen(model, page.group)
        Page.Countdown -> CountdownScreen(model)
        Page.Look, Page.Remind, is Page.Card -> {} // only on a phone
        Page.History -> HistoryScreen(model.sessions, model.period, model.offset, model.files, object : HistoryActions {
            override fun show(period: Period, offset: Int) { model.period = period; model.offset = offset }
            override fun open(day: LocalDate) = model.open(day)
            override fun back() = model.home()
        })
        is Page.Day -> {
            val sessions = model.sessions.filter { it.day == page.day.toString() }
            LaunchedEffect(page) { sessions.forEach { model.look(it.id) } }
            DayScreen(page.day, sessions, model.tags, model.files, object : DayActions {
                override fun tagName(s: Session) = model.tagName(s)
                override fun video(s: Session) = model.video(s.id)
                override fun share(s: Session) = model.copyVideo(s)
                override fun saveVideo(s: Session) = model.saveVideo(s)
                override fun retag(s: Session, tag: String?) = model.retag(s, tag)
                override fun delete(s: Session) = model.delete(s)
                override fun back() = model.back()
                override val send get() = if (model.people.signedIn) { s: Session -> model.go(Page.Audience(s)) } else null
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
    val note = when (video) { Video.Making -> "making video"; Video.Failed -> "video failed"; else -> null }
    FinishedScreen(session.length, model.tagName(session), (video as? Video.Ready)?.seconds, note, object : FinishedActions {
        override fun share() { shared = if (model.copyVideo(session)) "copied" else "not copied" }
        override fun saveVideo() { saved = if (model.saveVideo(session)) "saved" else "not saved" }
        override fun done() = model.history()
        override fun play() { playing = !playing }
        override val shareWord get() = shared
        override val saveWord get() = saved
        override val send get() = if (model.people.signedIn) { { model.go(Page.Audience(session)) } } else null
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
    Row(Modifier.align(Alignment.TopEnd).padding(end = if (windows) 0.dp else 8.dp)) { // Windows has them wider, up to the edge
        val line = 1.6f
        Button("minimize", { state.isMinimized = true }) { drawLine(color, Offset(2f, 7f), Offset(12f, 7f), line) }
        Button("maximize", { resize() }) { drawRect(color, Offset(2.5f, 2.5f), Size(9f, 9f), style = Stroke(line)) }
        Button("close", close) { drawLine(color, Offset(2.5f, 2.5f), Offset(11.5f, 11.5f), line); drawLine(color, Offset(11.5f, 2.5f), Offset(2.5f, 11.5f), line) }
    }
}

@Composable
private fun Button(label: String, click: () -> Unit, draw: DrawScope.() -> Unit) = Press(label, click, Modifier.size(if (windows) 46.dp else 38.dp, 40.dp)) {
    Canvas(Modifier.align(Alignment.Center).size(14.dp)) { drawContext.transform.scale(density, density, Offset.Zero); draw() }
}
