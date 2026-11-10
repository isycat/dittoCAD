package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip

/** Marks the action bar's surface while it offers what can be made. */
const val CREATE_BAR = "create-bar"

/**
 * What can be made in the part: a sketch, a box, a cylinder, a construction plane, line, ray and point, and an element,
 * each its command's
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

/**
 * An icon-only tool in a bar, named by its tooltip, filled while it is the one in use: larger than a panel's buttons, a
 * comfortable size to hit and to read at a glance, as the bars of another app are.
 */
@Composable
fun ToolButton(icon: ImageVector, description: String, lit: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = if (lit) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
        HoverTooltip(tooltip = { Tip(description) }) {
            IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(TOOL_BUTTON)) {
                // Dimmed where it cannot act, as Material dims a disabled button, so it never looks like one that can.
                val tint = MaterialTheme.colorScheme.onSurfaceVariant.let { if (enabled) it else it.copy(alpha = DISABLED) }
                Icon(icon, description, Modifier.size(TOOL_ICON), tint = tint)
            }
        }
    }
}

// A bar's tools: the button, and the icon in it.
private val TOOL_BUTTON = 36.dp
private val TOOL_ICON = 22.dp

// How strongly a tool that cannot act now is drawn: Material's disabled content alpha.
private const val DISABLED = 0.38f

/** A command's keys as a tooltip adds them, " (Ctrl+K)", or nothing for a command without keys. */
fun keysOf(workspace: Workspace, command: String): String = workspace.keymap.keysFor(command)?.let { " ($it)" }.orEmpty()

// What the bar offers, in its order.
private val CREATES =
    listOf(
        SketchCommands.NEW_SKETCH,
        Commands.ADD_BOX,
        Commands.ADD_CYLINDER,
        Commands.ADD_PLANE,
        Commands.ADD_LINE,
        Commands.ADD_RAY,
        Commands.ADD_POINT,
        Commands.NEW_ELEMENT,
    )
