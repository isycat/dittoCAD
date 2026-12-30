package dittocad.desktop

import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.startup.SplashArt
import com.isycat.compose.startup.SplashColors
import com.isycat.compose.startup.SplashLayout
import com.isycat.compose.startup.SplashWord
import dittocad.ui.PanelCornerRadius
import dittocad.ui.Session
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** What dittoCAD does between starting and its window drawing, in order: the opening card's steps. */
const val OPENING_WORKSPACE = "Preparing the workspace"
const val OPENING_WINDOW = "Opening the window"
val OPENING_STEPS = listOf(OPENING_WORKSPACE, OPENING_WINDOW)

/**
 * The face of dittoCAD's opening card, drawn by compose-lib as other host apps draw theirs, laid out as the
 * ditto apps' About: the icon over the name, "ditto" in the text colour and "CAD" bold in the accent.
 */
fun dittoCard(): SplashArt {
    val colors = DarkColors
    return SplashArt(
        name = listOf(SplashWord("ditto", colors.onSurface), SplashWord("CAD", colors.primary, bold = true)),
        colors = SplashColors(
            colors.surfaceLow,
            colors.outlineVariant,
            colors.surfaceHighest,
            colors.primary,
            colors.onSurfaceVariant,
        ),
        cornerRadius = PanelCornerRadius.value,
        layout = SplashLayout.Titled,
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
