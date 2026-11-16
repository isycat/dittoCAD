package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.model.evaluation.SolvedSketch

/** Marks how defined the open sketch is, in its inspector; a click lists what can still move. */
const val SKETCH_FREEDOM = "sketch-freedom"

/** Marks each row of the list of what can still move in a sketch. */
const val FREE_ROW = "free-row"

/** How defined a sketch is, in words: over-constrained, fully defined, or how many ways it can still move. */
fun freedomText(solved: SolvedSketch): String = when {
    solved.conflicting.isNotEmpty() -> "Over-constrained"
    solved.freedom.count == 0 -> "Fully defined"
    else -> "${solved.freedom.count} free"
}

/**
 * How defined the open sketch is; where something can still move, a click opens the list of what can, each named as
 * the Elements panel names it, lit in the drawing while the pointer is on it, picked by a click, added with Shift.
 */
@Composable
fun SketchFreedom(session: Session, solved: SolvedSketch, modifier: Modifier = Modifier) {
    var listed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val free = freeItems(session, solved)
    val colour = when {
        solved.conflicting.isNotEmpty() -> colors.error
        free.isEmpty() -> colors.onSurfaceVariant
        else -> colors.primary
    }
    val pick = if (free.isEmpty()) {
        Modifier
    } else {
        Modifier.pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable { listed = true }
    }
    Box(modifier.testTag(SKETCH_FREEDOM).then(pick).padding(vertical = 4.dp)) {
        Text(freedomText(solved), style = MaterialTheme.typography.bodyMedium, color = colour)
        if (listed && free.isNotEmpty()) FreeList(session, solved, free) { listed = false }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FreeList(session: Session, solved: SolvedSketch, free: List<SketchItem>, close: () -> Unit) {
    val mode = session.view.sketch
    val names = sketchOf(session, mode.feature)?.let { SketchNames(it, solved) } ?: return
    DropdownMenu(expanded = true, onDismissRequest = {
        mode.hovered = null
        close()
    }) {
        ClosesOnEscape {
            mode.hovered = null
            close()
        }
        free.forEach { item ->
            val name = when (item) {
                is SketchItem.Point -> names.point(item.id)
                is SketchItem.Curve -> names.curve(item.id)
                is SketchItem.Constraint, is SketchItem.Region -> return@forEach
            }
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().testTag(FREE_ROW).padding(horizontal = 12.dp, vertical = 6.dp)
                    .onPointerEvent(PointerEventType.Enter) { mode.hovered = item }
                    .onPointerEvent(PointerEventType.Exit) { if (mode.hovered == item) mode.hovered = null }
                    .onPointerEvent(PointerEventType.Press) { mode.pick(item, adding = it.keyboardModifiers.isShiftPressed) },
            )
        }
    }
}

/** What can still move in the open sketch: its free points and the curves that move with them. */
fun freeItems(session: Session, solved: SolvedSketch): List<SketchItem> {
    val sketch = sketchOf(session, session.view.sketch.feature) ?: return emptyList()
    return solved.freedom.points.map { SketchItem.Point(it) } +
        sketch.curves.filter { curveIsFree(it, solved) }.map { SketchItem.Curve(it.id) }
}
