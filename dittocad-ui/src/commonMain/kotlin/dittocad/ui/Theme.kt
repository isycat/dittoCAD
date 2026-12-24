package dittocad.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.LocalOuterShadows
import com.isycat.compose.ui.TitleBarDefaults
import dittocad.viewport.Rgb

/**
 * cardSTUDIO's theme with dittoCAD's lavender: every role of cardSTUDIO's scheme, the accents turned 12° towards blue
 * and the dark surfaces turned to hue 244 at seven tenths of their saturation, so the chrome reads cool rather than plum.
 */
val DittoColorScheme = darkColorScheme(
    primary = Color(0xFFBCB1F1),
    onPrimary = Color(0xFF1F1650),
    primaryContainer = Color(0xFF322E63),
    onPrimaryContainer = Color(0xFFE3DDFF),
    secondary = Color(0xFFD3CAF5),
    onSecondary = Color(0xFF241F3D),
    secondaryContainer = Color(0xFF37364B),
    onSecondaryContainer = Color(0xFFE4DDFF),
    background = Color(0xFF111118),
    onBackground = Color(0xFFECEBF5),
    // The panes, the viewport and the title bar's tab in front are all the background, so the tab runs on into them.
    surface = Color(0xFF111118),
    onSurface = Color(0xFFECEBF5),
    surfaceVariant = Color(0xFF262533),
    onSurfaceVariant = Color(0xFFA9A7C1),
    outline = Color(0xFF76748D),
    outlineVariant = Color(0xFF363545),
    surfaceContainerLowest = Color(0xFF0D0C13),
    surfaceContainerLow = Color(0xFF15151D),
    surfaceContainer = Color(0xFF1D1C28),
    surfaceContainerHigh = Color(0xFF242330),
    surfaceContainerHighest = Color(0xFF2B2A3A),
    surfaceBright = Color(0xFF313040),
    surfaceDim = Color(0xFF111118),
    error = Color(0xFFF2B8B5),
)

/** What the geometry decides in a body's favour, as a cut target found from overlap. */
val Included = Color(0xFF9FD9A8)

/**
 * The colour of a warning: something worth knowing where nothing failed, as two parts that overlap, a drop refused, two
 * commands on one key. Yellow, readable on the dark panels; red is for what failed alone (report 618).
 */
val WarningColour = Color(0xFFF2C14E)

/** What a warning's words stand on, where they need a ground of their own. */
val WarningContainer = Color(0xFF4A3B12)

/** The colour of construction geometry's icons: planes, lines, rays and points. */
val Constructing = Color(0xFFDAAA3F)

/** The colour of what cuts: a cutting plane while it is selected, as a cut's volume is drawn. */
val CutRed = Color(0xFFDC5050)

/** How round the corners of panels, fields and menus are. */
val PanelCornerRadius = 12.dp

private val DittoShapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(PanelCornerRadius))

/** The colours of every menu, the app's own and those the platform draws. */
val DittoMenuColours = menuColoursOf(DittoColorScheme)

/**
 * The theme: the colours, the shapes, every text style in the title bar's bundled Roboto, and the platform's menus in
 * the app's menu colours. Text and icons that name no colour are drawn in the theme's text colour wherever they stand,
 * as on a page of the host's Preferences, which has no surface of dittoCAD's under it to say one.
 */
@Composable
fun DittoTheme(content: @Composable () -> Unit) {
    // Made once: a typography made anew would compose every text under the theme again.
    val family = TitleBarDefaults.fontFamily()
    val typography = remember(family) { Typography().inFamily(family) }
    MaterialTheme(colorScheme = DittoColorScheme, shapes = DittoShapes, typography = typography) {
        CompositionLocalProvider(LocalContentColor provides DittoColorScheme.onSurface, LocalOuterShadows provides true) {
            PlatformMenus(DittoMenuColours, content)
        }
    }
}

/** The title bar's own colour, as compose-lib's bar draws dittoCAD's (TitleBarDefaults.colors' bar). */
private val TitleBarDefaultsBar = Color(0xFF1F2026)

/**
 * dittoCAD's colours for what the editor module host draws in its window: the host gives the base (its tab bar, menu,
 * quick search, Preferences and dialogs), and dittoCAD's own look goes on top of it, never the host's
 * (docs/ux-standards.md, "The app's look is its own"). Every role is one of [DittoColorScheme]'s, so the host's
 * widgets read as dittoCAD's own: the lavender accent, its selection and focus, its surfaces and text.
 */
val DittoHostColors = toolkit.ui.EditorColors(
    window = DittoColorScheme.background,
    panel = DittoColorScheme.surfaceContainerLow,
    panelRaised = DittoColorScheme.surfaceContainer,
    header = TitleBarDefaultsBar,
    field = DittoColorScheme.surfaceContainerLowest,
    fieldHover = DittoColorScheme.surfaceContainerLow,
    border = DittoColorScheme.outlineVariant,
    borderStrong = DittoColorScheme.surfaceBright,
    hover = DittoColorScheme.surfaceContainerHigh,
    pressed = DittoColorScheme.surfaceContainerHighest,
    text = DittoColorScheme.onSurface,
    textSecondary = DittoColorScheme.onSurfaceVariant,
    textMuted = DittoColorScheme.outline,
    textDisabled = DittoColorScheme.onSurface.copy(alpha = 0.38f),
    accent = DittoColorScheme.primary,
    accentStrong = DittoColorScheme.primaryContainer,
    selection = DittoColorScheme.primaryContainer,
    selectionInactive = DittoColorScheme.secondaryContainer,
    focus = DittoColorScheme.primary,
    error = DittoColorScheme.error,
)

/**
 * [content], drawn by the editor module host's widgets, in dittoCAD's colours ([DittoHostColors]) and dittoCAD's own
 * theme: inside the host's theme, which gives the base, so what dittoCAD puts on top is what shows.
 */
@Composable
fun DittoOnHost(content: @Composable () -> Unit) {
    CompositionLocalProvider(toolkit.ui.LocalColors provides DittoHostColors) {
        DittoTheme(content)
    }
}

/** A theme colour as the viewport's renderer takes it. */
fun Color.toRgb(): Rgb = Rgb((red * MAX_CHANNEL).toInt(), (green * MAX_CHANNEL).toInt(), (blue * MAX_CHANNEL).toInt())

private const val MAX_CHANNEL = 255

/** Every one of these styles in [family]. */
private fun Typography.inFamily(family: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)
