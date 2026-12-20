package dittocad.desktop

import com.isycat.compose.startup.SplashArt
import com.isycat.compose.startup.SplashColors
import com.isycat.compose.startup.SplashLayout
import com.isycat.compose.startup.SplashWord
import dittocad.ui.DittoColorScheme
import dittocad.ui.PanelCornerRadius
import dittocad.ui.Session
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** What dittoCAD does between starting and its window drawing, in order: the opening card's steps. */
const val OPENING_WORKSPACE = "Preparing the workspace"
const val OPENING_WINDOW = "Opening the window"
val OPENING_STEPS = listOf(OPENING_WORKSPACE, OPENING_WINDOW)

/**
 * The face of dittoCAD's opening card, drawn by compose-lib as other host apps draw theirs, laid out as the design mockup:
 * the name, "ditto" in the text colour and "CAD" in the accent, with the icon over its end, screen-blended onto it.
 */
fun dittoCard(): SplashArt {
    val colors = DittoColorScheme
    return SplashArt(
        name = listOf(SplashWord("ditto", colors.onBackground), SplashWord("CAD", colors.primary)),
        colors = SplashColors(
            colors.surfaceContainerLow,
            colors.outlineVariant,
            colors.surfaceVariant,
            colors.primary,
            colors.onSurfaceVariant,
        ),
        cornerRadius = PanelCornerRadius.value,
        // Measured from the mockup: the icon starts 0.54 of its size back from the name's end, its top 0.72 above the baseline.
        layout = SplashLayout.OverNameEnd(across = -0.54f, up = 0.72f),
    )
}

/**
 * The opening card's icon: the app icon artwork, scaled by the build (`AppIcon.kt`) and read here as an image, so the card has it
 * from its first frame rather than after Skia starts.
 */
fun cardIcon(): BufferedImage {
    val art = checkNotNull(Session::class.java.getResourceAsStream(APP_ICON_RESOURCE)) { "The app's icon is missing from its resources" }
    return art.use(ImageIO::read)
}
