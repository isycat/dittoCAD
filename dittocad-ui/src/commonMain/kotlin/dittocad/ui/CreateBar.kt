package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Marks the bar of what can be made, at the top of the viewport. */
const val CREATE_BAR = "create-bar"

/** What can be made in the part, at the top of the viewport whenever no sketch is open, as a bar of its own. */
@Composable
fun CreateBar(workspace: Workspace, session: Session, modifier: Modifier = Modifier) {
    ActionBar(modifier.testTag(CREATE_BAR)) { CreateActions(workspace, session) }
}

/**
 * What can be made in the part: a sketch, a box, a cylinder, a construction plane and an element, each its command's
 * icon, lit while it waits for its place. The contents alone, for whichever bar holds them.
 */
@Composable
fun RowScope.CreateActions(workspace: Workspace, session: Session) {
    CREATES.mapNotNull { id -> workspace.commands.firstOrNull { it.id == id } }.forEach { command ->
        val lit = command.id == SketchCommands.NEW_SKETCH && session.view.sketch.placing
        ToolButton(checkNotNull(command.icon), command.title + keysOf(workspace, command.id), lit, command.available(workspace)) {
            workspace.runCommand(command.id)
        }
    }
}

/** A bar of actions over the viewport: [content] in a row on the raised surface bars have. */
@Composable
fun ActionBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = BAR_SHADOW,
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** An icon-only tool in a bar, named by its tooltip, filled while it is the one in use. */
@Composable
fun ToolButton(icon: ImageVector, description: String, lit: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = if (lit) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
        PanelButton(icon, description, enabled, onClick)
    }
}

/** A command's keys as a tooltip adds them, " (Ctrl+K)", or nothing for a command without keys. */
fun keysOf(workspace: Workspace, command: String): String = workspace.keymap.keysFor(command)?.let { " ($it)" }.orEmpty()

// What the bar offers, in its order.
private val CREATES =
    listOf(SketchCommands.NEW_SKETCH, Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.ADD_PLANE, Commands.NEW_ELEMENT)
