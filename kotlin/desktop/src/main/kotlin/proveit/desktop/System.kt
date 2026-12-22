package proveit.desktop

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import java.io.File
import proveit.ui.Files
import proveit.ui.Type

/** Where a computer keeps an app's files. PROVEIT_HOME is for trying things out without touching the real sessions. */
fun standardFiles(): Files {
    val data = System.getenv("XDG_DATA_HOME")?.ifEmpty { null } ?: (System.getProperty("user.home") + "/.local/share")
    return Files(System.getenv("PROVEIT_HOME")?.let(::File) ?: File(data, "proveit"))
}

fun loadType() {
    Type.big = FontFamily(Font("SofiaSansExtraCondensed-ExtraBold.ttf", FontWeight.ExtraBold))
    Type.words = FontFamily(Font("SofiaSans-Bold.ttf", FontWeight.Bold), Font("SofiaSans-Medium.ttf", FontWeight.Medium))
}
