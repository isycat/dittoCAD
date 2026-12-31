package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.Popover
import com.isycat.compose.ditto.Side
import com.isycat.editormodule.host.HostMenu

const val APP_NAME = "dittoCAD"

/** The title of the start page. */
val START_TITLE: String get() = Language.spoken.start()

/**
 * The groups of rows of dittoCAD's menu: every command in [Commands.MENU]'s groups. With no document in front, as on the
 * start tab, it lists only what can run there: what acts on a document is not offered where there is none.
 */
internal fun appMenuGroups(workspace: Workspace): List<List<Command>> {
    val noDocument = workspace.front == null
    return Commands.MENU.map { group ->
        group.filter { id -> !noDocument || workspace.available(id) }.map { id -> workspace.commandsById.getValue(id) }
    }.filter { it.isNotEmpty() }
}

/** [command] as a menu lists it: its icon and title as they stand now, and the keys that do the same; chosen, it runs. */
internal fun menuItemOf(workspace: Workspace, command: Command): MenuItem {
    val look = command.offeredLook(workspace)
    return MenuItem(
        look.title,
        look.icon,
        keysReaching(workspace, command.id).orEmpty(),
        enabled = workspace.available(command.id),
        deletes = command.id in DELETES,
    ) { workspace.runCommand(command.id) }
}

private val DELETES = setOf(Commands.DELETE)

/** The groups of [commands] as a menu lists them, a line between two. */
internal fun menuEntriesOf(workspace: Workspace, commands: List<List<Command>>): List<MenuEntry> =
    commands.flatMapIndexed { index, group -> listOf(MenuLine).take(index) + group.map { menuItemOf(workspace, it) } }

/** The letter of each of a menu's rows, from its words as shown ([mnemonicsOf]). */
internal fun menuLettersOf(texts: List<String>): List<Char?> = mnemonicsOf(texts).mapIndexed { row, at -> at?.let(texts[row]::get) }

/** A menu of [entries] by what it is called from, marked [tag], which Escape closes wherever the keyboard is. */
@Composable
internal fun OpenMenu(
    close: () -> Unit,
    tag: String? = null,
    side: Side = Side.Below,
    lettered: Boolean = false,
    entries: () -> List<MenuEntry>,
) {
    ClosesOnEscape(close)
    Menu(close, side, letters = if (lettered) ::menuLettersOf else null, tag = tag, entries = entries)
}

/** What a press opens under it that is no menu, as a list whose rows have actions of their own; Escape or a press elsewhere closes it. */
@Composable
internal fun OpenPopover(close: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    ClosesOnEscape(close)
    Popover(close, modifier, content = content)
}

/** dittoCAD's menu ([appMenuGroups]) as the host's menu lists a document's commands: the groups apart, each with its keys. */
internal fun appMenuItems(workspace: Workspace): List<toolkit.ui.MenuItem> = appMenuGroups(workspace).flatMapIndexed { index, group ->
    val rows = group.map { hostRowOf(workspace, it) }
    if (index == 0) rows else listOf(toolkit.ui.MenuItem.SEPARATOR) + rows
}

/** The command [id] as the host's menu lists it; null where it can't run. */
internal fun menuItem(workspace: Workspace, id: String): toolkit.ui.MenuItem? =
    workspace.commandsById.getValue(id).takeIf { workspace.available(id) }?.let { hostRowOf(workspace, it) }

private fun hostRowOf(workspace: Workspace, command: Command): toolkit.ui.MenuItem {
    val look = command.lookIn(workspace)
    return toolkit.ui.MenuItem(look.title, keysReaching(workspace, command.id), look.icon, enabled = workspace.available(command.id)) {
        workspace.runCommand(command.id)
    }
}

/** The menu's rows as the host orders them, with [openElsewhere] under its Open, and [reportKeys] beside its feedback row. */
internal fun dittoMenu(rows: HostMenu, openElsewhere: toolkit.ui.MenuItem?, reportKeys: String?): List<toolkit.ui.MenuItem> {
    val line = toolkit.ui.MenuItem.SEPARATOR
    return buildList {
        add(rows.new)
        addAll(rows.program)
        add(line)
        add(rows.open)
        openElsewhere?.let(::add)
        add(rows.recent)
        addAll(rows.directories)
        add(rows.save)
        add(rows.saveAs)
        add(rows.close)
        rows.showInFileManager?.let(::add)
        if (rows.document.isNotEmpty()) add(line)
        addAll(rows.document)
        add(line)
        add(rows.undo)
        add(rows.redo)
        add(line)
        addAll(listOfNotNull(rows.leftPanels, rows.bottomPanels))
        addAll(rows.panels)
        addAll(rows.overPanels)
        add(rows.quickSearch)
        add(rows.preferences)
        add(rows.shortcuts)
        // The host knows its row by what it does, so it adds no second one.
        rows.feedback?.let { add(toolkit.ui.MenuItem(checkNotNull(it.label), reportKeys, it.icon, action = it.action)) }
        addAll(listOfNotNull(rows.about, rows.quit))
    }
}
