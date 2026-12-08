package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip

/**
 * What can be done to what the inspector shows, as one row of small actions of one look under its name, going on to
 * a new line where the panel is narrow (reports 333, 373).
 */
@Composable
fun InspectorButtons(content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    Modifier.padding(top = 6.dp, bottom = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(ACTION_GAP),
    verticalArrangement = Arrangement.spacedBy(ACTION_GAP),
    content = content,
)

/**
 * One of the inspector's actions: its icon and, where [worded], its name, as the action bar and the menus draw the same
 * command, all of one height and one plain look; its [tip], or its name where it has only its icon, says in a tooltip
 * what it does. One that [destroys] what it acts on turns the error colour as the pointer is over it; the [main] one
 * of a few answers, as a failure's best fix, is filled in the accent.
 */
@Composable
fun InspectorAction(
    title: String,
    icon: ImageVector?,
    enabled: Boolean = true,
    destroys: Boolean = false,
    worded: Boolean = true,
    tip: String? = null,
    modifier: Modifier = Modifier,
    main: Boolean = false,
    onClick: () -> Unit,
) {
    val action = @Composable { ActionChip(title, icon, enabled, destroys, worded, main, modifier, onClick) }
    val said = tip ?: title.takeIf { !worded }
    if (said == null) action() else HoverTooltip(tooltip = { Tip(said) }, content = action)
}

@Composable
private fun ActionChip(
    title: String,
    icon: ImageVector?,
    enabled: Boolean,
    destroys: Boolean,
    worded: Boolean,
    main: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colours = MaterialTheme.colorScheme
    val tint = when {
        main -> colours.onPrimary
        hovered && enabled && destroys -> colours.error
        hovered && enabled -> colours.onSurface
        else -> colours.onSurfaceVariant
    }
    Row(
        modifier
            .height(ACTION_HEIGHT)
            .alpha(if (enabled) 1f else DISABLED)
            .background(
                when {
                    main -> if (hovered && enabled) lerp(colours.primary, colours.onSurface, MAIN_HOVER) else colours.primary
                    hovered && enabled -> colours.surfaceVariant
                    else -> colours.surface
                },
                MaterialTheme.shapes.small,
            )
            .border(1.dp, if (main) colours.primary else colours.outlineVariant, MaterialTheme.shapes.small)
            .hoverable(interaction)
            .pointerTarget()
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        icon?.let { Icon(it, title.takeIf { !worded }, Modifier.size(ACTION_ICON), tint = tint) }
        if (worded) Text(title, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

/** Opens what the inspector shows to edit, as a double click on it does, [tip] saying what that opens (report 359). */
@Composable
fun EditAction(tip: String, onClick: () -> Unit) =
    InspectorAction(EDIT_TITLE, Icons.Outlined.Edit, worded = false, tip = tip, modifier = Modifier.testTag(EDIT_TITLE), onClick = onClick)

/** Suppresses a feature, or unsuppresses a suppressed one: drawn as the command is, its icon alone, named in its tooltip. */
@Composable
fun SuppressAction(suppressed: Boolean, onClick: () -> Unit) = if (suppressed) {
    InspectorAction(UNSUPPRESS, Icons.Outlined.CheckCircle, worded = false, onClick = onClick)
} else {
    InspectorAction(SUPPRESS, Icons.Outlined.Block, worded = false, onClick = onClick)
}

/**
 * Deletes what the inspector shows, its icon alone, [tip] saying what goes with it (reports 359, 373). Edit, Suppress and
 * Delete are compact icons with tooltips wherever they show (owner report 696).
 */
@Composable
fun FlowRowScope.DeleteButton(tip: String, onClick: () -> Unit) = InspectorAction(
    DELETE_TITLE,
    Icons.Outlined.Delete,
    destroys = true,
    worded = false,
    tip = tip,
    modifier = Modifier.testTag(DELETE_TITLE),
    onClick = onClick,
)

/** What deleting is called, and the inspector's delete button's tag. */
val DELETE_TITLE: String get() = Language.spoken.delete()

/** What opening a feature or an element to edit is called. */
val EDIT_TITLE: String get() = Language.spoken.edit()

// Every action is this tall, its icon this big, this far from the next; a disabled one is this faint.
private val ACTION_HEIGHT = 28.dp
private val ACTION_ICON = 16.dp
private val ACTION_GAP = 6.dp
private const val DISABLED = 0.38f

// How far the main action's fill goes toward the text colour under the pointer, as a filled button's does.
private const val MAIN_HOVER = 0.12f

/** What the commands and the inspector's actions on links and on what shows call themselves, alike wherever drawn. */
val UNLINK_TITLE: String get() = Language.spoken.unlink()
val RELINK_TITLE: String get() = Language.spoken.linkAgain()
val HIDE_TITLE: String get() = Language.spoken.hide()
val SHOW_TITLE: String get() = Language.spoken.show()
val ISOLATE_TITLE: String get() = Language.spoken.isolatedView()

/** One of a [ModeToggle]'s modes: its [title], its [icon], and the [tip] its tooltip says, keys and all. */
data class Mode(val title: String, val icon: ImageVector, val tip: String = title)

/**
 * A tool's modes side by side, joined as one control, [chosen] filled in the accent: a click on another switches the tool
 * to it. Each says its word and its icon, its keys in its tooltip alone (owner, 2026-11-20: no key in a label).
 */
@Composable
fun ModeToggle(modes: List<Mode>, chosen: String, modifier: Modifier = Modifier, choose: (String) -> Unit) {
    val colours = MaterialTheme.colorScheme
    Row(
        modifier
            .padding(top = 10.dp, bottom = 4.dp)
            .height(ACTION_HEIGHT)
            .border(1.dp, colours.outlineVariant, MaterialTheme.shapes.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEach { mode -> HoverTooltip(tooltip = { Tip(mode.tip) }) { ModeChip(mode, mode.title == chosen) { choose(mode.title) } } }
    }
}

@Composable
private fun ModeChip(mode: Mode, chosen: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colours = MaterialTheme.colorScheme
    val tint = when {
        chosen -> colours.onPrimaryContainer
        hovered -> colours.onSurface
        else -> colours.onSurfaceVariant
    }
    Row(
        Modifier
            .testTag("$MODE_TAG:${mode.title}")
            .height(ACTION_HEIGHT)
            .background(
                when {
                    chosen -> colours.primaryContainer
                    hovered -> colours.surfaceVariant
                    else -> colours.surface
                },
                MaterialTheme.shapes.small,
            )
            .hoverable(interaction)
            .pointerTarget()
            .clickable(interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(mode.icon, null, Modifier.size(ACTION_ICON), tint = tint)
        Text(mode.title, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

/** Tags each of a [ModeToggle]'s modes, followed by its title. */
const val MODE_TAG = "mode"
