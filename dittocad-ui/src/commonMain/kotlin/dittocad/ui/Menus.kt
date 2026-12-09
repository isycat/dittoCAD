package dittocad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Architecture
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.isycat.compose.ui.TabbedTitleBar
import com.isycat.compose.ui.TitleBarDefaults
import com.isycat.compose.ui.TitleBarSearch
import com.isycat.compose.ui.TitleBarTab
import com.isycat.compose.ui.TitleBarUndoRedo
import com.isycat.compose.ui.TitleBarWindow
import com.isycat.compose.ui.TitleBarWindowButtons

const val APP_NAME = "dittoCAD"

/** The titles of the start page's and the settings' tabs. */
val START_TITLE: String get() = Language.spoken.start()
val SETTINGS_TITLE: String get() = Language.spoken.settings()

/**
 * The groups of rows of dittoCAD's menu: every command in [Commands.MENU]'s groups. With no document in front, as on the
 * start tab, it lists only what can run there: what acts on a document is not offered where there is none (owner,
 * 2026-12-02).
 */
internal fun appMenuGroups(workspace: Workspace): List<List<Command>> {
    val noDocument = workspace.front == null
    return Commands.MENU.map { group ->
        group.filter { id -> !noDocument || workspace.available(id) }.map { id -> workspace.commandsById.getValue(id) }
    }.filter { it.isNotEmpty() }
}

/** A command's menu row: its icon and title, and the keys that do the same at the end; a click runs it. */
@Composable
fun CommandMenuItem(workspace: Workspace, command: Command, letterAt: Int? = null, close: () -> Unit) {
    val shortcut = keysReaching(workspace, command.id)
    val look = command.lookIn(workspace)
    MenuRow(
        look.title,
        letterAt = letterAt,
        onClick = {
            close()
            workspace.runCommand(command.id)
        },
        leading = look.icon?.let { icon -> { Icon(icon, null, Modifier.size(MENU_ICON)) } },
        trailing = shortcut?.let { keys ->
            {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(keys, Modifier.padding(start = 24.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        },
        enabled = workspace.available(command.id),
    )
}

/**
 * A menu row as cardSTUDIO's, the one every menu of the app has: compact, with [title] between what [leading] and
 * [trailing] draw, its letter at [letterAt] underlined where its menu takes letters. Its title is never wrapped or cut
 * short: the row is as wide as its title and keys, and its menu as wide as its widest row.
 */
@Composable
fun MenuRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    letterAt: Int? = null,
) {
    val colours = MenuDefaults.itemColors()
    Row(
        // Lit under the pointer in the rounded shape every row of the app is lit in (owner report 236).
        modifier.height(MENU_ITEM_HEIGHT).padding(horizontal = MENU_ROW_INSET).clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .fillMaxWidth().widthIn(min = MENU_ROW_LEAST).padding(horizontal = MENU_ITEM_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { icon ->
            CompositionLocalProvider(
                LocalContentColor provides if (enabled) colours.leadingIconColor else colours.disabledLeadingIconColor,
            ) {
                icon()
            }
            Spacer(Modifier.width(MENU_TEXT_GAP))
        }
        // The letter that picks it underlined, where its menu takes letters (docs/ux-standards.md §4).
        Text(
            underlinedMark(markedAt(title, letterAt)),
            Modifier.weight(1f, fill = true),
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colours.textColor else colours.disabledTextColor,
            maxLines = 1,
            softWrap = false,
        )
        trailing?.let { keys ->
            CompositionLocalProvider(
                LocalContentColor provides if (enabled) colours.trailingIconColor else colours.disabledTrailingIconColor,
            ) {
                keys()
            }
        }
    }
}

/** The height of a menu row, in every menu. */
internal val MENU_ITEM_HEIGHT = 34.dp

/** A menu row's room at its ends, and between its icon and its text. */
internal val MENU_ITEM_PADDING = 12.dp
internal val MENU_TEXT_GAP = 12.dp

// How far in from the menu's sides a row's highlight stands; how narrow a row may be, as a menu's least width.
private val MENU_ROW_INSET = 4.dp
private val MENU_ROW_LEAST = 112.dp

/** The size of a menu row's icon. */
internal val MENU_ICON = 20.dp

/** dittoCAD's menu ([appMenuGroups]) as the host's menu lists a document's commands: the groups apart, each with its keys. */
internal fun appMenuItems(workspace: Workspace): List<toolkit.ui.MenuItem> = appMenuGroups(workspace).flatMapIndexed { index, group ->
    val rows = group.map { command ->
        val look = command.lookIn(workspace)
        toolkit.ui.MenuItem(look.title, keysReaching(workspace, command.id), look.icon, enabled = workspace.available(command.id)) {
            workspace.runCommand(command.id)
        }
    }
    if (index == 0) rows else listOf(toolkit.ui.MenuItem.SEPARATOR) + rows
}
