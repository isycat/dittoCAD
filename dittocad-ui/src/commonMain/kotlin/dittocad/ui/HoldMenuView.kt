package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull

/** Marks a tool's hold menu, and the hold mark on a button that has one. */
const val HOLD_MENU = "hold-menu"
const val HOLD_MARK = "hold-mark"

/** Marks the corner of a button round its hold mark that a click opens the hold menu from. */
const val HOLD_MARK_AREA = "hold-mark-area"

/**
 * A tool's button with a hold menu (docs/ux-standards.md §3): a click taps it ([tapTool]); a right click, or a press
 * held past the long-press time, opens its menu of ways, the first the picks place lit. The hold mark,
 * a small dim triangle on its lower right edge in the border's tone, apart from its icon, says it has one: it indicates,
 * and does not set the button apart (owner, 2026-11-16); a click on that corner opens the menu at once. Every such
 * tool has its menu and its mark whatever is picked, nothing included (owner, 2026-11-20).
 */
@Composable
fun HoldToolButton(workspace: Workspace, tool: HoldTool, icon: ImageVector, description: String, enabled: Boolean, lit: Boolean = false) {
    val menus = workspace.holdMenus
    val open = menus.open == tool
    val hasMenu = enabled && workspace.hasHoldMenu(tool)
    DisposableEffect(menus, tool) {
        menus.onBar += tool
        onDispose { menus.onBar -= tool }
    }
    Box(if (hasMenu) Modifier.holdOpens(tool) { menus.open(tool, workspace) } else Modifier) {
        // Lit while its menu is open, and while its key is held past the long-press time, so the hold is seen to be taken.
        ToolButton(icon, description, lit || open || workspace.heldKeys.holding(tool.tool), enabled) { workspace.runCommand(tool.tool) }
        // The mark is seen at a glance and is easy to hit: a click on its corner opens the menu at once (owner,
        // 2026-11-17).
        if (hasMenu) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(HOLD_MARK_REACH).testTag(HOLD_MARK_AREA)
                    .taps(tool) { menus.open(tool, workspace) },
            ) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(HOLD_MARK_INSET).size(HOLD_MARK_SIZE).testTag(HOLD_MARK)
                        .background(MaterialTheme.colorScheme.outlineVariant, CORNER),
                )
            }
        }
        if (open) HoldMenu(workspace, tool)
    }
}

/**
 * Waits for each press here: a right click calls [opens] at once (report 612); a press still down at the long-press
 * time calls it and keeps its release from clicking.
 */
private fun Modifier.holdOpens(key: Any?, opens: () -> Unit): Modifier {
    // Whether the press under way opened the menu, so its release clicks nothing.
    var opened = false
    var waiting = false
    return pointerPresses(key, PointerEventPass.Initial, holdMillis = {
        viewConfiguration.longPressTimeoutMillis.takeIf { waiting }
    }) { step ->
        when (step.kind) {
            StepKind.PRESS -> if (step.buttons.isSecondaryPressed) {
                step.consume()
                opens()
                opened = true
            } else {
                waiting = true
                opened = false
            }
            StepKind.HELD_STILL -> if (waiting) {
                waiting = false
                opens()
                opened = true
            }
            StepKind.RELEASE -> {
                if (opened) step.consume()
                opened = false
                waiting = false
            }
            else -> Unit
        }
    }
}

/** The hold menu open, where its tool's button is not on the bar to open it under: at [modifier]'s place. */
@Composable
fun UnanchoredHoldMenu(workspace: Workspace, modifier: Modifier) {
    val tool = workspace.holdMenus.open?.takeIf { it !in workspace.holdMenus.onBar } ?: return
    Box(modifier) { HoldMenu(workspace, tool) }
}

/**
 * [tool]'s rows, a row each with its letter underlined, lit where the selection can use it, the lit row Enter's: every
 * way, or the ways inferred and the tool itself.
 */
@Composable
private fun HoldMenu(workspace: Workspace, tool: HoldTool) {
    val menus = workspace.holdMenus
    DropdownMenu(expanded = true, onDismissRequest = menus::close, modifier = Modifier.testTag(HOLD_MENU)) {
        ClosesOnEscape(menus::close)
        workspace.holdRows(tool).forEachIndexed { index, way ->
            val usable = workspace.available(way.id)
            val lit = index == menus.lit && usable
            DropdownMenuItem(
                text = { Text(underlinedMark(way.marked), style = MaterialTheme.typography.bodyMedium) },
                onClick = { menus.run(workspace, way) },
                modifier = Modifier.testTag(way.title).height(MENU_ITEM_HEIGHT).padding(horizontal = HOLD_ROW_INSET)
                    .clip(MaterialTheme.shapes.small)
                    .then(if (lit) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier).pointerTarget(),
                leadingIcon = workspace.commands.firstOrNull { it.id == way.id }?.icon?.let { icon ->
                    { Icon(icon, null, Modifier.size(MENU_ICON)) }
                },
                enabled = usable,
                contentPadding = PaddingValues(horizontal = MENU_ITEM_PADDING),
            )
        }
    }
}

// The hold mark: a small triangle at the button's lower right edge, in the tone of borders, not of icons
// (docs/ux-standards.md §3), and the corner round it a click opens the menu from.
private val HOLD_MARK_SIZE = 8.dp
private val HOLD_MARK_REACH = 14.dp
private val HOLD_MARK_INSET = 1.dp
private val HOLD_ROW_INSET = 4.dp
private val CORNER = GenericShape { size, _ ->
    moveTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(0f, size.height)
    close()
}
