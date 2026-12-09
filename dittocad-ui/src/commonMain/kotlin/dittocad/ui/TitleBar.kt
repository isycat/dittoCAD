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

/**
 * The window's title bar, the window's own on Windows ([window]), as cardSTUDIO's: the app's icon and name, the
 * menu behind the hamburger, the start page's tab, its icon alone and pinned first, a closable tab for each part and
 * the settings, with a + that shows the start page, the command search (unless hidden in the settings), then undo and redo for the part in front.
 */
@Composable
fun DittoTitleBar(workspace: Workspace, window: TitleBarWindow?, icon: Painter?) {
    SideEffect { PanelWork.seen("DittoTitleBar") }
    val front = workspace.document
    // What the bar shows of each session, read through states that tell it only when what it shows changes: an edit
    // that changes nothing shown, as each frame of a drag, does not draw the bar again.
    val words = remember(front) {
        derivedStateOf(structuralEqualityPolicy()) {
            UndoWords(
                front?.undoSteps.orEmpty(),
                front?.redoSteps.orEmpty(),
                canUndo = front?.undoes == true,
                canRedo = front?.canRedo == true,
                leavesTool = front?.toolOpen == true,
            )
        }
    }.value
    fun withKeys(label: String, command: String) = workspace.keymap.keysFor(command)?.let { "$label ($it)" } ?: label
    TabbedTitleBar(
        tabs = workspace.tabs.map { tab ->
            val (title, symbol) = when (tab) {
                is Tab.Part -> tab.session.title to Icons.Outlined.ViewInAr
                is Tab.Drawing -> drawingTitle(tab) to Icons.Outlined.Architecture
                Tab.Start -> START_TITLE to Icons.Outlined.Home
                Tab.Settings -> SETTINGS_TITLE to Icons.Outlined.Settings
                is Tab.Reading -> tab.name to Icons.Outlined.ViewInAr
            }
            TitleBarTab(
                title,
                icon = { Icon(symbol, null) },
                tooltip = (tab as? Tab.Part)?.session?.place ?: (tab as? Tab.Drawing)?.let { "$title, of ${it.session.title}" } ?: title,
                dirty = (tab as? Tab.Part)?.session?.let { session ->
                    remember(session) { derivedStateOf(structuralEqualityPolicy()) { session.dirty } }.value
                } == true,
                // The start page's tab is just its icon, and never closes.
                onClose = if (tab == Tab.Start) null else ({ workspace.requestClose(tab) }),
                key = tab,
                iconOnly = tab == Tab.Start,
            )
        },
        selectedTabIndex = workspace.tabs.indexOf(workspace.shown),
        onTabSelected = { workspace.show(workspace.tabs[it]) },
        title = APP_NAME,
        appIcon = icon?.let { painter -> { Image(painter, null, Modifier.size(APP_ICON)) } },
        window = window,
        windowButtons = TitleBarWindowButtons.Compact,
        menu = { expanded, close -> AppMenu(expanded, workspace, close) },
        menuDescription = Language.spoken.menu(),
        // The command search box, unless the settings hide it; its keys open the palette either way.
        search = TitleBarSearch(
            onClick = { workspace.runCommand(Commands.PALETTE) },
            placeholder = Language.spoken.commands(),
            shortcut = workspace.keymap.keysFor(Commands.PALETTE),
            hidden = workspace.paletteOpen,
        ).takeIf { workspace.panels.commandBox },
        undoRedo = front.let { session ->
            val (undoSteps, redoSteps) = words.undo to words.redo
            TitleBarUndoRedo(
                canUndo = words.canUndo,
                canRedo = words.canRedo,
                onUndo = { session?.undo() },
                onRedo = { session?.redo() },
                // Each names what it would do: "Undo Set Distance of plate to 25 mm".
                // With a tool open, undo leaves it, undoing no step: it names none.
                undoTooltip = withKeys(
                    listOfNotNull(Language.spoken.undo(), undoSteps.firstOrNull().takeUnless { words.leavesTool }).joinToString(" "),
                    Commands.UNDO,
                ),
                redoTooltip = withKeys(listOfNotNull(Language.spoken.redo(), redoSteps.firstOrNull()).joinToString(" "), Commands.REDO),
                undoSteps = undoSteps,
                redoSteps = redoSteps,
                onUndoSteps = { session?.undo(it) },
                onRedoSteps = { session?.redo(it) },
            )
        },
        // The + after the tabs opens a new empty document, in front, as a browser's opens a new page.
        onNewTab = workspace::newDocument,
        onMoveTab = workspace::move,
        newTabDescription = withKeys(Language.spoken.newDocument(), Commands.NEW_DOCUMENT),
        tabTitleMaxWidth = TAB_TITLE_MAX_WIDTH,
        // The tab in front in the panes' colour, running on into what it shows.
        colors = TitleBarDefaults.colors(selectedTab = MaterialTheme.colorScheme.surface),
    )
}

/** What undo and redo would do, as the title bar names them, and whether each can. */
private data class UndoWords(
    val undo: List<String>,
    val redo: List<String>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    /** Whether undo leaves a tool open now, undoing no step. */
    val leavesTool: Boolean,
)

/** The titles of the start page's and the settings' tabs. */
val START_TITLE: String get() = Language.spoken.start()
val SETTINGS_TITLE: String get() = Language.spoken.settings()

/**
 * The menu behind the hamburger: every command in [Commands.MENU]'s groups, each with the keys that run it. With no
 * document in front, as on the start tab, it lists only what can run there: what acts on a document is not offered
 * where there is none (owner, 2026-12-02).
 */
@Composable
private fun AppMenu(expanded: Boolean, workspace: Workspace, close: () -> Unit) {
    if (!expanded) return
    // Its rows take letters as the right button's menu's do (docs/ux-standards.md §4).
    LetteredMenu(workspace, appMenuGroups(workspace), close)
}

/** The groups of rows of the menu behind the hamburger, as [AppMenu] lists them. */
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

private val TAB_TITLE_MAX_WIDTH = 200.dp

// The size compose-lib's bar centres the app's icon at.
private val APP_ICON = 16.dp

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

/** What a drawing's tab is called: the drawing's name, while the document has it. */
private fun drawingTitle(tab: Tab.Drawing): String = tab.session.document.drawingsById[tab.drawing]?.name ?: DRAWING_NAME
