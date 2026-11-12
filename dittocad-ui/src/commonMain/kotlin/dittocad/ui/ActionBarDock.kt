package dittocad.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip

/** Whether the action bar has anything to offer in [session] now: a sketch's tools, what can be made, or the selection's actions. */
fun actionBarShows(workspace: Workspace, session: Session): Boolean =
    session.view.sketch.feature != null || session.view.inPart || selectionActions(workspace).isNotEmpty()

private fun selectionActions(workspace: Workspace) = workspace.commands.filter { it.forSelection && it.available(workspace) }

/**
 * The one action bar (owner report 169), only what fits what is being done: in a sketch, the sketch's tools; elsewhere,
 * what can be made in the part being edited, then the selection's actions where something is selected. It stands
 * where the panels keep it, at the bottom's middle at first, and its grip carries it to any corner or the top's middle,
 * as the view cube is carried. A sketch's question about a conflicting constraint stands beside it, towards the
 * viewport's middle.
 */
@Composable
fun DockedActionBar(workspace: Workspace, session: Session) {
    if (!actionBarShows(workspace, session)) return
    val place = workspace.panels.bar
    val carrying = rememberAnchorCarrying(Docked.BAR, place, workspace.panels.cube) { anchor, atEdge ->
        workspace.panels.bar = anchor
        atEdge?.let { workspace.panels.cubeAtEdge = !it }
    }
    val sketch = session.view.sketch.feature
    val prompt = @Composable { if (sketch != null) ConflictPrompt(session, sketch) }
    Column(carrying.modifier.testTag(ACTION_BAR), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!place.top) prompt()
        ActionBar(Modifier.height(ACTION_BAR_HEIGHT).testTag(if (sketch != null) SKETCH_BAR else CREATE_BAR)) {
            Grip(carrying.carry)
            if (sketch != null) SketchActions(workspace, session) else PartActions(workspace, session)
        }
        if (place.top) prompt()
    }
}

/**
 * Outside a sketch: with nothing selected, what can be made in the part being edited; with something, what acts on it
 * (owner report 288).
 */
@Composable
private fun RowScope.PartActions(workspace: Workspace, session: Session) {
    val making = session.view.inPart && session.view.selection == Selection.Empty
    if (making) CreateActions(workspace, session)
    val actions = selectionActions(workspace)
    if (actions.isEmpty()) return
    if (making) {
        VerticalDivider(
            Modifier.height(DIVIDER).padding(horizontal = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
    Row(Modifier.testTag(SELECTION_ACTIONS), verticalAlignment = Alignment.CenterVertically) {
        actions.forEach { command ->
            val look = command.lookIn(workspace)
            val icon = checkNotNull(look.icon) { "${command.id} is offered by the selection without an icon" }
            ToolButton(icon, look.title + keysOf(workspace, command.id), lit = false) { workspace.runCommand(command.id) }
        }
    }
}

/** What carries the action bar: pulled past [CARRY_DEAD_ZONE], the bar goes with the pointer. */
@Composable
private fun Grip(carry: Carry) {
    val deadZone = with(LocalDensity.current) { CARRY_DEAD_ZONE.toPx() }
    val input = Modifier.pointerInput(carry) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var pulled = Offset.Zero
            var carried = false
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                pulled += change.positionChange()
                carried = carried || pulled.getDistance() > deadZone
                if (carried) {
                    change.consume()
                    carry.carry(pulled)
                }
                if (!change.pressed) break
            }
            if (carried) carry.letGo()
        }
    }
    HoverTooltip(tooltip = { Tip(MOVE) }) {
        Box(
            Modifier.width(GRIP_WIDTH).fillMaxHeight().pointerHoverIcon(PointerIcon.Hand).then(input).testTag(ACTION_BAR_GRIP),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.DragIndicator, MOVE, Modifier.size(GRIP_ICON), tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Marks the action bar, its grip, and the selection's actions in it. */
const val ACTION_BAR = "action-bar"
const val ACTION_BAR_GRIP = "action-bar-grip"
const val SELECTION_ACTIONS = "selection-actions"

/** How tall the action bar stands. */
val ACTION_BAR_HEIGHT = 48.dp

private const val MOVE = "Move"
private val GRIP_WIDTH = 20.dp
private val GRIP_ICON = 20.dp
private val DIVIDER = 28.dp
