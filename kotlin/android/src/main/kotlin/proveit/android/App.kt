package proveit.android

import android.app.Application
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import proveit.Store
import proveit.ui.Files
import proveit.ui.Type

/**
 * The process. Android makes one of these before anything else, and the model
 * lives here: the screen (an Activity) comes and goes, and an alarm can start
 * the process without any screen.
 */
class App : Application() {
    var model: Model
        get() = made ?: Files(filesDir).let { Model(this, it, Store(BundledSQLiteDriver(), it.database.path)) }.also { made = it }
        set(value) { made = value }
    private var made: Model? = null

    override fun onCreate() {
        super.onCreate()
        Type.big = FontFamily(Font("SofiaSansExtraCondensed-ExtraBold.ttf", assets, FontWeight.ExtraBold))
        Type.words = FontFamily(Font("SofiaSans-Bold.ttf", assets, FontWeight.Bold), Font("SofiaSans-Medium.ttf", assets, FontWeight.Medium))
        bigType = Typeface.createFromAsset(assets, "SofiaSansExtraCondensed-ExtraBold.ttf")
        Notices.prepare(this)
    }

    companion object { /** For drawing on pictures. */ lateinit var bigType: Typeface }
}
