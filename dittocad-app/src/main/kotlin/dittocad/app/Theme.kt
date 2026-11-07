package dittocad.app

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

/** The interface's colours and text styles; dark first, one place to change them. */
object Theme {
    val window = Color(0xFF16171A)
    val panel = Color(0xFF1D1F23)
    val raised = Color(0xFF262930)
    val line = Color(0xFF30333A)
    val text = Color(0xFFE6E8EC)
    val muted = Color(0xFF9AA0AA)
    val accent = Color(0xFFFFAA3C)
    val good = Color(0xFF7CC48A)
    val bad = Color(0xFFE06C6C)
    val tag = Color(0xE0101114)

    /** The same colours as Material 3's dark scheme, which compose-lib's components read. */
    val material = darkColorScheme(
        primary = accent,
        onPrimary = window,
        background = window,
        onBackground = text,
        surface = panel,
        onSurface = text,
        surfaceContainer = panel,
        outline = line,
        error = bad,
    )

    val body = TextStyle(color = text, fontSize = 13.sp)
    val small = TextStyle(color = muted, fontSize = 11.sp)
    val heading = TextStyle(color = muted, fontSize = 11.sp, letterSpacing = 0.8.sp)
    val code = TextStyle(color = text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
}
