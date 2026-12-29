package dittocad.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.LocalOuterShadows
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoMaterial
import dittocad.viewport.Rgb
import toolkit.ui.interfaceFonts
import com.isycat.compose.ditto.DittoTheme as SharedTheme

/**
 * The shared design's colours ([DarkColors]) by Material's names, as [DittoMaterial] gives them to Material's components, for
 * what is drawn outside a composition: the model's marks, the opening card, the window behind the interface.
 */
val DittoColorScheme = with(DarkColors) {
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = primary,
        onSecondary = onPrimary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = surface,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = surface,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceHighest,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        surfaceDim = surface,
        surfaceBright = surfaceBright,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHighest,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = error,
        onError = surface,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
    )
}

/** What the geometry decides in a body's favour, as a cut target found from overlap. */
val Included = DarkColors.success

/**
 * The colour of a warning: something worth knowing where nothing failed, as two parts that overlap, a drop refused, two
 * commands on one key. Yellow, readable on the dark panels; red is for what failed alone (report 618).
 */
val WarningColour = DarkColors.warning

/** What a warning's words stand on, where they need a ground of their own. */
val WarningContainer = DarkColors.warningContainer

/** The colour of construction geometry's icons: planes, lines, rays and points. */
val Constructing = DarkColors.constructing

/** The colour of what cuts: a cutting plane while it is selected, as a cut's volume is drawn. */
val CutRed = DarkColors.cut

/** How round the corners of panels, fields and menus are. */
val PanelCornerRadius = 12.dp

/** The colours of the menus the platform draws. */
val DittoMenuColours = menuColoursOf(DittoColorScheme)

/** The shared design's theme with dittoCAD's look in it ([DittoOnHost]), for what stands in no window of the host's. */
@Composable
fun DittoTheme(content: @Composable () -> Unit) = SharedTheme(fonts = interfaceFonts) { DittoOnHost(content) }

/**
 * What dittoCAD draws within the host's theme, which is the shared design's: Material's components in the design's
 * colours, type and corners, and the platform's menus in its colours. Text and icons that name no colour are drawn in the
 * text colour wherever they stand, as on a page of the host's Preferences, which has no surface of dittoCAD's under it.
 */
@Composable
fun DittoOnHost(content: @Composable () -> Unit) = DittoMaterial {
    CompositionLocalProvider(LocalContentColor provides Ditto.colors.onSurface, LocalOuterShadows provides true) {
        PlatformMenus(DittoMenuColours, content)
    }
}

/** A theme colour as the viewport's renderer takes it. */
fun Color.toRgb(): Rgb = Rgb((red * MAX_CHANNEL).toInt(), (green * MAX_CHANNEL).toInt(), (blue * MAX_CHANNEL).toInt())

private const val MAX_CHANNEL = 255
