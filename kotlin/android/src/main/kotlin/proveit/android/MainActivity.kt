package proveit.android

import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import proveit.ui.LocalStill
import proveit.ui.LocalTextScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import proveit.ui.Page
import proveit.ui.Palette

/** The one window. Which page it shows is the model's business. */
class MainActivity : ComponentActivity() {
    private val app get() = application as App
    val model get() = app.model

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        demo(app, intent)
        model.activity = this
        if (saved == null) intent.data?.let(model::opened)
        // The page draws behind the status bar and the navigation bar.
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent { Everything() }
        // Half a second would be late for a start together. In a room this goes on in the background, for those who talk.
        lifecycleScope.launch { while (true) { if (model.busy) { if (model.page == Page.Countdown) model.startTogether() else model.tick() }; delay(if (model.page == Page.Countdown) 40 else 500) } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); intent.data?.let(model::opened) }
    override fun onStart() { super.onStart(); model.activity = this; model.front(true) }
    override fun onStop() { model.front(false); super.onStop() }
    override fun onDestroy() { if (model.activity === this) model.activity = null; super.onDestroy() }

    // permissions

    private var answer: CompletableDeferred<Boolean>? = null
    private val question = registerForActivityResult(RequestPermission()) { answer?.complete(it) }
    private val one = Mutex() // one question at a time
    fun allows(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PERMISSION_GRANTED

    /** Asks unless it is known. After two refusals Android says no by itself. */
    suspend fun ask(permission: String): Boolean = one.withLock {
        if (allows(permission)) return true
        CompletableDeferred<Boolean>().also { answer = it; question.launch(permission) }.await()
    }
    /** The same for a thread that may wait. */
    fun askAndWait(permission: String) = runBlocking { lifecycleScope.launch { ask(permission) }.join(); allows(permission) }

    fun later(work: suspend () -> Unit) {
        if (working) return
        working = true
        lifecycleScope.launch { try { work() } finally { working = false } }
    }
    private var working = false

    /** Opens this app's page in the settings, the only place to take back a no. */
    fun openSettings() { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))) }

    @Composable
    private fun Everything() {
        val config = LocalConfiguration.current
        Palette.dark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val page = model.page
        BackHandler(page != Page.Start || model.people.news != null) { if (page == Page.Start) model.people.news = null else model.goBack() }

        val filming = page == Page.Recording && !model.face.paused
        val awake = page == Page.Recording || page is Page.Waiting || page == Page.Countdown
        LaunchedEffect(awake) { if (awake) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON) }
        // The page that shows the camera opens it itself.
        LaunchedEffect(filming, page) { if (filming) model.camera.on(this@MainActivity) else if (page != Page.Look) model.camera.off() }

        val black = page == Page.Recording || page == Page.Countdown || page == Page.Look
        val light = !black && page !is Page.Finished && page !is Page.Shared && !Palette.dark
        LaunchedEffect(page, light) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = !black && !Palette.dark
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                // Nothing but the time, and the hour of the day is not it.
                if (page == Page.Recording || page == Page.Countdown) hide(WindowInsetsCompat.Type.statusBars()) else show(WindowInsetsCompat.Type.statusBars())
            }
        }
        val still = demoStill || remember(page) { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
        CompositionLocalProvider(LocalStill provides still, LocalTextScale provides config.fontScale.coerceIn(0.85f, 1.6f),
            // The app makes its small words larger itself, so Android must not do it again.
            LocalDensity provides Density(resources.displayMetrics.density, 1f)) {
            // Keeps how far a page was scrolled, for going back to it.
            rememberSaveableStateHolder().SaveableStateProvider(page.toString()) { Screen(model) }
        }
    }
}
