package dittocad.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * The colours of a menu the platform draws, as a text field's Cut, Copy, Paste and Select all: those of the app's own
 * menus, so no menu is the platform's bright white in a dark window (owner, 2026-11-24).
 */
data class MenuColours(val background: Color, val text: Color, val hover: Color, val disabled: Color)

/** The colours of the app's own menus in [scheme]: its container, its words, a pointer's hover over an item. */
fun menuColoursOf(scheme: ColorScheme): MenuColours = MenuColours(
    background = scheme.surfaceContainer,
    text = scheme.onSurface,
    hover = scheme.onSurface.copy(alpha = HOVER).compositeOver(scheme.surfaceContainer),
    disabled = scheme.onSurface.copy(alpha = DISABLED),
)

/** [content] with every menu the platform draws in [colours]. */
@Composable
internal expect fun PlatformMenus(colours: MenuColours, content: @Composable () -> Unit)

private const val HOVER = 0.08f
private const val DISABLED = 0.38f
