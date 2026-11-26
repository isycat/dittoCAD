package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * The window's painters of its icons, one for each icon however many places draw it: a painter of a vector icon is a
 * tree of its paths made from the icon, and each row of the elements panel made one for each of its icons as it came
 * into view, a sixth of the time a row took to compose. A painter drawn at once in many places draws each from the
 * same cached picture where they are the same size. Made again for another density.
 */
internal class IconPainters {
    private val made = HashMap<ImageVector, Painter>()
    private var density: Density? = null

    /** How many painters have been made. */
    var count = 0
        private set

    internal fun of(icon: ImageVector, at: Density): Painter? {
        if (at != density) {
            made.clear()
            density = at
        }
        return made[icon]
    }

    internal fun keep(icon: ImageVector, painter: Painter) {
        made[icon] = painter
        count++
    }
}

/** The window's [IconPainters]; none, each icon its own painter. */
internal val LocalIconPainters = staticCompositionLocalOf<IconPainters?> { null }

/** The painter of [icon]: the window's, made the first time any place asks for it. */
@Composable
internal fun iconPainter(icon: ImageVector): Painter {
    val painters = LocalIconPainters.current ?: return rememberVectorPainter(icon)
    painters.of(icon, LocalDensity.current)?.let { return it }
    return rememberVectorPainter(icon).also { painters.keep(icon, it) }
}
