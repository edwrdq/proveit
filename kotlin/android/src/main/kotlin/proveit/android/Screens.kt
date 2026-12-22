package proveit.android

import android.app.TimePickerDialog
import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import proveit.Plan
import proveit.Session
import proveit.ui.*
import proveit.Words as Times

@Composable
fun Screen(model: Model) {
    if (model.page == Page.Start) model.people.news?.let { return NewsScreen(it.first, it.second) { model.people.news = null } }
    when (val page = model.page) {
        Page.Start -> StartScreen(model)
        Page.Look -> LookScreen(model)
        Page.Remind -> RemindScreen(model)
        Page.Recording -> RecordingScreen(model)
        is Page.Leftover -> LeftoverScreen(model, page.session)
        is Page.Finished -> FinishedScreen(model, page.session)
        is Page.Card -> CardScreen(model, page.session)
        Page.History -> HistoryScreen(model)
        is Page.Day -> DayScreen(model, page.day)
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
    }
}

/** Reference: design/screens/phone-start.png. */
@Composable
fun StartScreen(model: Model) {
    val focus = LocalFocusManager.current
    Whole(modifier = Modifier.pointerInput(Unit) {
        // A tap anywhere ends typing, before what was tapped hears of it.
        awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); focus.clearFocus() }
    }) { f ->
        // Larger text needs more room above, for the two links, and below, for the other two.
        val scale = LocalTextScale.current; val above = maxOf(98.u, (88 * scale + 8).u); val below = maxOf(254.u, (212 + 44 * scale).u)
        // Scrolls only if it does not fit, with very many tags or very large text.
        Box(Modifier.fillMaxSize().padding(top = f.top).imePadding()) {
            Column(Modifier.padding(bottom = if (WindowInsets.isImeVisible) 0.u else below).fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 28.u, top = above, bottom = 24.u)) {
                Tags(model)
                Modes(model.choice, Modifier.padding(top = 44.u), model::choose)
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = f.top)) {
            Row(Modifier.fillMaxWidth().background(Palette.paper).padding(horizontal = 26.u).padding(bottom = 8.u), Arrangement.SpaceBetween) {
                Wordmark(Modifier.size(211.u, 58.u))
                Column(horizontalAlignment = Alignment.End) { Link("history", 20, go = model::history); Link("friends", 20, modifier = Modifier.offset(y = (-4).u), go = model::friends) }
            }
        }
        if (WindowInsets.isImeVisible) return@Whole
        Link("remind", 20, modifier = Modifier.align(Alignment.BottomStart).padding(start = 26.u, bottom = 226.u)) { model.go(Page.Remind) }
        Link("look", 20, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 26.u, bottom = 226.u)) { model.go(Page.Look) }
        StartCircle(start = model::start)
    }
}

/** Tags, and `new`. Holding a tag turns it into a field with `delete` next to it. */
@Composable
private fun Tags(model: Model) {
    // The tag whose name is being typed. "" is a new one.
    var editing by remember { mutableStateOf<String?>(null) }
    Flow(30, 8, Modifier.padding(end = 20.u)) {
        model.tags.forEachIndexed { i, tag ->
            val on = model.choice.tag == tag.id
            if (editing == tag.id) {
                Field("tag name", tag.name, 28) { name -> editing = null; if (name != null) model.renameTag(tag.id, name) }
                // On touching: letting go comes after the field has lost its focus, and this is gone then.
                Box(Modifier.semantics { contentDescription = "delete ${tag.name}"; role = Role.Button; onClick { model.deleteTag(tag.id); true } }
                    .pointerInput(tag.id) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); editing = null; model.deleteTag(tag.id) } }) { Words("delete", 28, underline = true) }
            } else Press(tag.name, { model.choose(model.choice.copy(tag = if (on) null else tag.id)) }, Modifier.penCircle(on, PenSize.SMALL, i), on, { editing = tag.id }) { Words(tag.name, 28) }
        }
        if (editing == "") Field("tag name", "", 28) { name -> editing = null; if (name != null) model.addTag(name) }
        else Press("new tag", { editing = "" }) { Words("new", 28, underline = true) }
    }
}

/** Stopwatch, timer and pomodoro with their numbers. Also for a room. */
@Composable
fun Modes(choice: Choice, modifier: Modifier = Modifier, choose: (Choice) -> Unit) = Column(modifier, Arrangement.spacedBy(16.u)) {
    Mode("stopwatch", Plan.Mode.STOPWATCH, choice, choose) {}
    Mode("timer", Plan.Mode.TIMER, choice, choose) { number -> number("timer minutes", choice.timer, if (choice.timer == 1) " minute" else " minutes") { choice.copy(timer = it) } }
    Mode("pomodoro", Plan.Mode.POMODORO, choice, choose) { number ->
        number("work minutes", choice.work, " / ") { choice.copy(work = it) }
        number("break minutes", choice.rest, "") { choice.copy(rest = it) }
    }
}

/** Puts a number that turns into a field when it is tapped: label, value, the words after it, and what a new value changes. */
private typealias NumberMaker = @Composable (String, Int, String, (Int) -> Choice) -> Unit

@Composable
private fun Mode(word: String, mode: Plan.Mode, choice: Choice, choose: (Choice) -> Unit, numbers: @Composable (NumberMaker) -> Unit) {
    val on = choice.mode == mode
    var editing by remember { mutableStateOf<String?>(null) }
    // The circle goes around the numbers too.
    Row(Modifier.height(80.u).penCircle(on, PenSize.LARGE, mode.ordinal)) {
        Press(word, { choose(choice.copy(mode = mode)) }, Modifier.height(80.u), on) { Big(word, 80, 80) }
        // On the line that the big word stands on.
        Row(Modifier.padding(start = 12.u).height(80.u).offset(y = 13.u), verticalAlignment = Alignment.CenterVertically) {
            numbers { label, value, after, change ->
                if (editing == label) {
                    Field(label, "", 24, digits = true) { typed ->
                        editing = null
                        typed?.toIntOrNull()?.takeIf { it > 0 }?.let { choose(change(it).copy(mode = mode)) }
                    }
                    Words(after, 24)
                } else Press("$label, $value", { choose(choice.copy(mode = mode)); editing = label }) { Words("$value$after", 24) }
            }
        }
    }
}

/** Checks the framing before starting: the live picture from edge to edge, and the same red circle. */
@Composable
fun LookScreen(model: Model) = Whole(Color.Black) { f ->
    var refused by remember { mutableStateOf(false) }
    val screen = model.activity
    var view by remember { mutableStateOf<PreviewView?>(null) }
    // Asked again after a visit to the settings.
    LaunchedEffect(view, model.front) {
        val v = view ?: return@LaunchedEffect
        if (screen == null || demoStill) return@LaunchedEffect
        if (screen.ask(android.Manifest.permission.CAMERA)) { refused = false; model.camera.on(screen, v.surfaceProvider) } else refused = true
    }
    AndroidView({ PreviewView(it).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER; contentDescription = "camera"; view = this } }, Modifier.fillMaxSize())
    if (refused) Press("allow the camera", { screen?.openSettings() }, Modifier.padding(start = 26.u, top = f.top + 98.u)) { Column { Big("allow the", 80, 78, color = Palette.chalk); Big("camera", 80, 78, color = Palette.chalk) } }
    // Lower than on the start screen, to cover less of the picture.
    StartCircle(170 + f.low / 1.u, model::start)
}

/** Which days, and when. No day picked means no reminders. */
@Composable
fun RemindScreen(model: Model) = BigPage("remind me") {
    val reminder = model.reminder; val screen = model.activity
    var allowed by remember { mutableStateOf(true) }
    LaunchedEffect(model.front) { allowed = Notices.allowed(model.app) || android.os.Build.VERSION.SDK_INT >= 33 && reminder.weekdays.isEmpty() }
    Margin {
        Flow(34, 8, Modifier.padding(start = 12.u)) {
            val first = WeekFields.of(language()).firstDayOfWeek
            for (i in 0L..6L) {
                val day: DayOfWeek = first.plus(i); val number = day.value % 7 + 1; val on = number in reminder.weekdays // 1 is sunday, as on the iPhone
                Press(day.getDisplayName(TextStyle.FULL_STANDALONE, language()), {
                    model.remind(reminder.copy(weekdays = if (on) reminder.weekdays - number else reminder.weekdays + number))
                    if (!on && screen != null) screen.later { if (android.os.Build.VERSION.SDK_INT >= 33) screen.ask(android.Manifest.permission.POST_NOTIFICATIONS); allowed = Notices.allowed(model.app) }
                }, Modifier.penCircle(on, PenSize.SMALL, i.toInt()), on) { Words(day.getDisplayName(TextStyle.SHORT_STANDALONE, language()).lowercase().trimEnd('.'), 28) }
            }
        }
        // The normal Android clock, which knows about 12 and 24 hours.
        val whole = screen == null || DateFormat.is24HourFormat(screen)
        val shown = if (whole) "%d:%02d".format(reminder.hour, reminder.minute) else "%d:%02d %s".format((reminder.hour + 11) % 12 + 1, reminder.minute, if (reminder.hour < 12) "am" else "pm")
        Press("time, $shown", { screen?.let { TimePickerDialog(it, { _, h, m -> model.remind(model.reminder.copy(hour = h, minute = m)) }, reminder.hour, reminder.minute, whole).show() } }) { Big(shown, 118, 110) }
        if (allowed) Words("only on days you have not worked yet", 20, line = 26, wrap = true)
        else PageWord("allow notifications", 24) { model.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, model.app.packageName)) }
    }
}

/** Reference: design/screens/phone-recording.png and phone-recording-dimmed.png. */
@Composable
fun RecordingScreen(model: Model) = Whole(Color.Black) { f ->
    val face = model.face; val people = model.people
    var dim by remember { mutableStateOf(demoDim) }
    // Only this window gets darker, so everything else is as bright as it was, also when the app is left.
    val window = model.activity?.window
    LaunchedEffect(dim) { window?.attributes = window.attributes.apply { screenBrightness = if (dim) 0.02f else -1f } }
    DisposableEffect(Unit) { onDispose { window?.attributes = window.attributes.apply { screenBrightness = -1f } } }
    val spoken = "${face.hours} hours ${face.minutes.toInt()} minutes, ${if (face.paused) "paused" else if (face.onBreak) "break" else "recording"}"
    // The digits reach from 33 to 682. Between the camera hole and the words, they get the same space above and below.
    val down = maxOf(0.u, f.top + (f.height - f.low - 90.u - f.top - 649.u) / 2 - 33.u)
    Press(if (dim) "$spoken, brighten the screen" else "$spoken, dim the screen", { dim = !dim }, Modifier.fillMaxWidth().padding(top = down).height(700.u)) { Clock(face, dim) }
    if (dim) return@Whole
    people.group?.let { group ->
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 26.u).padding(bottom = 96.u + f.low), Arrangement.SpaceBetween) {
            Box(Modifier.weight(1f)) { Words(people.hears.joinToString("  ") { it.username }, 24, color = Palette.chalk) }
            VoiceWords(people, group, Palette.chalk, 24)
        }
    }
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 26.u).padding(bottom = 34.u + f.low), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // A long tag gets smaller. The two words to press never do.
        BoxWithConstraints(Modifier.weight(1f, fill = false)) { BigLines(listOf(if (face.onBreak) "break" else face.tag.orEmpty()), 52, maxWidth - 48.u, color = Palette.chalk) }
        val pause = if (face.paused) "resume" else "pause"
        Press(pause, model::pauseOrResume) { Big(pause, 52, 56, color = Palette.chalk) }
        EndWord(model::end)
    }
}

/** Hours above minutes with the dot between them, where the design has them. Dimmed, they are thin outlines. */
@Composable
private fun Clock(face: Face, outlined: Boolean) {
    // Two digits of hours leave less room beside them, so they and the dot both get smaller.
    val narrow = face.hours.length > 1; val u = 1.u
    Canvas(Modifier.fillMaxSize()) {
        val one = u.toPx(); val c = drawContext.canvas.nativeCanvas
        fun line(text: String, size: Int, baseline: Float) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = App.bigType; textSize = size * one; letterSpacing = -0.02f; color = Palette.chalk.toArgb() }
            if (outlined) {
                p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 3 * one
                c.drawText(text, 18 * one, baseline * one, p)
                p.style = android.graphics.Paint.Style.FILL; p.color = android.graphics.Color.BLACK
            }
            c.drawText(text, 18 * one, baseline * one, p)
        }
        line(face.hours, if (narrow) 340 else 452, 349.6f)
        line(face.minutes, 452, 681.6f)
    }
    val d = if (narrow) 72 else 108
    RecordingDot(!face.paused, Modifier.offset(((if (narrow) 330 else 280) - d / 2).u, (206 - d / 2).u).size(d.u))
}

/** Ending takes holding the word for about a second, while a pen circle closes around it. A short tap says `hold`. A screen reader's tap ends at once. */
@Composable
private fun EndWord(end: () -> Unit) {
    var hint by remember { mutableStateOf(false) }
    val drawn = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val buzz = LocalHapticFeedback.current
    val now by rememberUpdatedState(end)
    val line = penShape(PenSize.SMALL, 1); val side = 14.u; val width = 3.u
    LaunchedEffect(hint) { if (hint) { delay(1200); hint = false } }
    Box(Modifier.semantics { contentDescription = "end"; role = Role.Button; onClick { now(); true } }
        .drawBehind {
            val path = Path().apply { addPath(line); transform(Matrix().apply { translate(-side.toPx(), 0f); scale((size.width + 2 * side.toPx()) / 200f, size.height / 100f) }) }
            pen(path, drawn.value, Palette.chalk, width.toPx())
        }
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                val pen = scope.launch { drawn.animateTo(1f, tween(900, easing = LinearEasing)) }
                // null: still held down when the time was up.
                val held = withTimeoutOrNull(900) { tryAwaitRelease() } == null
                pen.cancel(); scope.launch { drawn.snapTo(0f) }
                if (held) { buzz.performHapticFeedback(HapticFeedbackType.LongPress); now() } else hint = true
            })
        }) { Big(if (hint) "hold" else "end", 52, 56, color = Palette.chalk) }
}

/** The app was killed during a session. Carry on, or end it where it stopped. */
@Composable
fun LeftoverScreen(model: Model, session: Session) = Whole { f ->
    BigLines(listOfNotNull(Times.length(session.length), model.tagName(session)?.let { "of $it" }), 118, f.width - 50.u, Modifier.padding(start = 26.u, top = f.top + 20.u))
    Column(Modifier.align(Alignment.BottomStart).padding(start = 26.u, bottom = 48.u + f.low), Arrangement.spacedBy(16.u)) {
        Press("carry on", model::carryOn) { Big("carry on", 80, 84) }
        Press("end it", model::endLeftover) { Big("end it", 80, 84) }
    }
}

/** Reference: design/screens/phone-finished.png. */
@Composable
fun FinishedScreen(model: Model, session: Session) = Whole { f ->
    Footage(model, session, Modifier.fillMaxWidth().height(f.height - 324.u - f.low))
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(324.u + f.low).padding(bottom = 32.u + f.low)) {
        BigLines(listOfNotNull(Times.length(session.length), model.tagName(session)?.let { "of $it" }), 118, f.width - 48.u, Modifier.padding(start = 24.u, top = 24.u))
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().padding(horizontal = 26.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Press("share", { model.go(Page.Card(session)) }, Modifier.background(Palette.ink).heightIn(min = 56.u).padding(horizontal = 30.u)) { Words("share", 24, Modifier.align(Alignment.Center), color = Palette.paper) }
            SaveWord(model, session, 22)
            Press("done", model::history) { Words("done", 22, line = 56) }
        }
    }
}

/** `save video`. Its own word reports what happened. */
@Composable
fun SaveWord(model: Model, session: Session, size: Int) {
    var word by remember(session.id) { mutableStateOf("save video") }
    if (model.video(session.id) is Video.Ready) ActionWord(word, size = size) { word = model.saveVideo(session) } else if (model.video(session.id) != Video.None) Words("save video", size)
}

/** The card as it will be sent, what to send, and Android's share sheet. */
@Composable
fun CardScreen(model: Model, session: Session) = Whole { f ->
    var shape by remember { mutableStateOf(ShareCard.Shape.TALL) }
    var moving by remember { mutableStateOf(false) }
    val people = model.people; val ready = model.video(session.id) is Video.Ready
    LaunchedEffect(session.id) { model.look(session.id) }
    val card = ShareCard(session.length, model.tagName(session), shape)
    val shown = produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, shape) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { card.image(Film.read(model.files.still(session.id), 1440)).asImageBitmap() }.getOrNull() }
    }.value
    Column(Modifier.fillMaxSize().padding(horizontal = 26.u).padding(top = f.top, bottom = 32.u + f.low), Arrangement.spacedBy(14.u)) {
        if (people.signedIn && ready) {
            // `to friends`, or what became of it.
            val job = people.jobs.firstOrNull { it.session == session.id && it.friends != null }
            Link(if (job != null) job.error ?: "sending" else if (people.feed.mine.any { it.session == session.id }) "shared" else "to friends") { model.go(Page.Audience(session)) }
        }
        // Same height for both shapes, so the words below stay put.
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { if (shown != null) androidx.compose.foundation.Image(shown, "the card", Modifier.fillMaxSize()) }
        Flow(36, 6, Modifier.padding(start = 14.u)) { Pick("tall", shape == ShareCard.Shape.TALL, 0) { shape = ShareCard.Shape.TALL }; Pick("square", shape == ShareCard.Shape.SQUARE, 1) { shape = ShareCard.Shape.SQUARE } }
        Row(Modifier.fillMaxWidth().padding(start = 14.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Flow(36, 6, Modifier.weight(1f)) { Pick("picture", !moving, 2) { moving = false }; if (ready) Pick("video", moving, 3) { moving = true } }
            SolidWord("share") {
                val folder = model.shareFolder()
                if (moving) model.shareFile(card.video(model.files.video(session.id), folder), "video/mp4") else model.shareFile(card.picture(model.files.still(session.id), folder), "image/jpeg")
            }
        }
    }
}
