package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.outerShadow

/**
 * The one surface everything floating over the model stands on: panels, the action bar, the path at the top, the status
 * and the view menu, the size editor and prompts (regression case 234). Far more see-through than a window's chrome, so the
 * model shows through; one definition, so they all change together.
 */
@Composable
fun FloatingSurface(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.medium, content: @Composable () -> Unit) = Surface(
    shape = shape,
    color = floatingColour(),
    // Its words in the theme's text colour, as on every other surface: a colour of its own has no text colour paired.
    contentColor = MaterialTheme.colorScheme.onSurface,
    modifier = modifier.outerShadow(FLOATING_SHADOW, shape),
    content = content,
)

/**
 * A [FloatingSurface] the pointer passes through but for what in it takes the pointer itself, as its buttons do: what
 * only tells, as a notice, never takes a press or a drag meant for the model under it (Support Wabeco, 2026-11-25: a
 * notice over the middle of the view took the drag that should have turned it).
 */
@Composable
fun SeeThroughSurface(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.medium, content: @Composable () -> Unit) =
    Box(modifier.outerShadow(FLOATING_SHADOW, shape).background(floatingColour(), shape).clip(shape)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
    }

/** The colour of [FloatingSurface], for what draws its own. */
@Composable
fun floatingColour(): Color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FLOATING_ALPHA)

/** A field's fill on a floating surface: see-through black, so it reads as sunk into it (regression case 234). */
val FieldFill = Color.Black.copy(alpha = 0.28f)

private const val FLOATING_ALPHA = 0.78f
private val FLOATING_SHADOW = 6.dp
