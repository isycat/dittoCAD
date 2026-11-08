package dittocad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import com.isycat.compose.ui.TabbedTitleBar
import com.isycat.compose.ui.TitleBarDefaults
import com.isycat.compose.ui.TitleBarSearch
import com.isycat.compose.ui.TitleBarTab
import com.isycat.compose.ui.TitleBarUndoRedo
import com.isycat.compose.ui.TitleBarWindow
import com.isycat.compose.ui.TitleBarWindowButtons

const val APP_NAME = "dittoCAD"

/**
 * The window's title bar, the window's own on Windows ([window]), as cardSTUDIO's: the app's icon and name, the
 * menu behind the hamburger, a closable tab for each open part with a + for a new one, the command search, then undo
 * and redo for the part in front.
 */
@Composable
fun DittoTitleBar(workspace: Workspace, window: TitleBarWindow?, icon: Painter?) {
    val front = workspace.front
    fun withKeys(label: String, command: String) = workspace.keymap.keysFor(command)?.let { "$label ($it)" } ?: label
    TabbedTitleBar(
        tabs = workspace.sessions.map { session ->
            TitleBarTab(
                session.title,
                icon = { Icon(Icons.Outlined.ViewInAr, null) },
                tooltip = session.title,
                onClose = { workspace.close(session) },
                key = session,
            )
        },
        selectedTabIndex = workspace.sessions.indexOf(front),
        onTabSelected = { workspace.show(workspace.sessions[it]) },
        title = APP_NAME,
        appIcon = icon?.let { painter -> { Image(painter, null, Modifier.size(APP_ICON)) } },
        window = window,
        windowButtons = TitleBarWindowButtons.Compact,
        menu = { expanded, close -> AppMenu(expanded, workspace, close) },
        menuDescription = "Menu",
        search = TitleBarSearch(
            onClick = { workspace.runCommand(Commands.PALETTE) },
            placeholder = "Commands",
            shortcut = workspace.keymap.keysFor(Commands.PALETTE),
            hidden = workspace.paletteOpen,
        ),
        undoRedo = TitleBarUndoRedo(
            canUndo = front.canUndo,
            canRedo = front.canRedo,
            onUndo = front::undo,
            onRedo = front::redo,
            undoTooltip = withKeys("Undo", Commands.UNDO),
            redoTooltip = withKeys("Redo", Commands.REDO),
        ),
        onNewTab = workspace::newPart,
        onMoveTab = workspace::move,
        newTabDescription = withKeys("New part", Commands.NEW_PART),
        tabTitleMaxWidth = TAB_TITLE_MAX_WIDTH,
        // The tab in front in the panes' colour, running on into what it shows.
        colors = TitleBarDefaults.colors(selectedTab = MaterialTheme.colorScheme.surface),
    )
}

/** The menu behind the hamburger: every command in [Commands.MENU]'s groups, each with the keys that run it. */
@Composable
private fun AppMenu(expanded: Boolean, workspace: Workspace, close: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = close) {
        Commands.MENU.forEachIndexed { index, group ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
            group.forEach { id ->
                val command = workspace.commands.first { it.id == id }
                MenuItem(command, close, workspace.available(id), workspace.keymap.keysFor(id)) { workspace.runCommand(id) }
            }
        }
    }
}

/** A menu row as cardSTUDIO's: the command's icon and title, and the keys that do the same at the end. */
@Composable
private fun MenuItem(command: Command, close: () -> Unit, enabled: Boolean, shortcut: String?, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(command.title, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = command.icon?.let { icon -> { Icon(icon, null, Modifier.size(MENU_ICON)) } },
        trailingIcon = shortcut?.let { keys ->
            {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(keys, Modifier.padding(start = 24.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        },
        enabled = enabled,
        onClick = {
            close()
            action()
        },
        modifier = Modifier.height(MENU_ITEM_HEIGHT),
        contentPadding = PaddingValues(horizontal = 12.dp),
    )
}

private val TAB_TITLE_MAX_WIDTH = 200.dp

// The size compose-lib's bar centres the app's icon at.
private val APP_ICON = 16.dp
private val MENU_ITEM_HEIGHT = 34.dp
private val MENU_ICON = 20.dp
