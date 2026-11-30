package dittocad.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Marks the action bar's surface while it offers what can be made. */
const val CREATE_BAR = "create-bar"

/**
 * What can be made in the part: a sketch, a box, a cylinder, a construction plane, line and point, and an element,
 * each its command's
 * icon, lit while it waits for its place. The contents alone, for whichever bar holds them.
 */
@Composable
fun RowScope.CreateActions(workspace: Workspace, session: Session) {
    CREATES.mapNotNull { id -> workspace.commandsById[id] }.forEach { command ->
        val lit = command.id == SketchCommands.NEW_SKETCH && session.view.sketch.placing
        val description = command.title + keysOf(workspace, command.id)
        val tool = HoldTools.of(command.id)
        if (tool == null) {
            ToolButton(checkNotNull(command.icon), description, lit, command.available(workspace)) { workspace.runCommand(command.id) }
        } else {
            HoldToolButton(workspace, tool, checkNotNull(command.icon), description, command.available(workspace))
        }
    }
}

/**
 * A bar of actions over the viewport: [content] in a row on the raised surface bars have. Wider than the room it has,
 * whatever the window and the edit context, it keeps to that room and its row scrolls along, the wheel moving it and
 * an arrow at each end with more beyond, the row fading away under it, so nothing is out of reach and nothing round it moves.
 */
@Composable
fun ActionBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    FloatingSurface(modifier) {
        val along = rememberScrollState()
        Box {
            Row(
                Modifier.fadedEnds(along, Orientation.Horizontal).scrollsWhileDragging(along, Orientation.Horizontal)
                    .horizontalScroll(along).wheelScrollsAlong(along)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
            HorizontalScrollHints(along)
        }
    }
}

/**
 * An icon-only tool in a bar, named by its tooltip, filled while it is the one in use: larger than a panel's buttons, a
 * comfortable size to hit and to read at a glance, as the bars of another app are.
 */
@Composable
fun ToolButton(icon: ImageVector, description: String, lit: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    // Dimmed where it cannot act, and lit while it waits, as every icon button is.
    PanelButton(icon, description, enabled, selected = lit, size = TOOL_BUTTON, iconSize = TOOL_ICON, onClick = onClick)
}

// A bar's tools: the button, and the icon in it.
private val TOOL_BUTTON = 36.dp
private val TOOL_ICON = 22.dp

/** A command's keys as a tooltip adds them, " (Ctrl+K)" or " (P F)", or nothing for a command no keys reach. */
fun keysOf(workspace: Workspace, command: String): String = keysReaching(workspace, command)?.let { " ($it)" }.orEmpty()

/**
 * The keys that run [command]: its own, or for a way of a hold menu without keys of its own, its tool's keys and then
 * its letter in the menu, "P F" (report 627): keys pressed one after another are written with a space between them,
 * never a comma, which would read as separate shortcuts (owner, 2026-11-24). Null where no keys reach it.
 */
fun keysReaching(workspace: Workspace, command: String): String? = workspace.keymap.keysFor(command)
    ?: HoldTools.menuOf(command)?.let { (tool, way) -> workspace.keymap.keysFor(tool.tool)?.let { "$it ${way.letter}" } }

// What the bar offers, in its order.
private val CREATES =
    listOf(
        SketchCommands.NEW_SKETCH,
        SketchCommands.NEW_SPACE_SKETCH,
        Commands.ADD_BOX,
        Commands.ADD_CYLINDER,
        Commands.ADD_PRISM,
        Commands.ADD_SPHERE,
        Commands.ADD_CODE,
        Commands.ADD_PLANE,
        Commands.ADD_LINE,
        Commands.ADD_POINT,
        Commands.NEW_ELEMENT,
    )
