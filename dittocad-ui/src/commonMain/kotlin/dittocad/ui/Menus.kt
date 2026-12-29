package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.Popover
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.Side

const val APP_NAME = "dittoCAD"

/** The title of the start page. */
val START_TITLE: String get() = Language.spoken.start()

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
    val gap = with(LocalDensity.current) { POPOVER_GAP.roundToPx() }
    Popup(remember(gap) { UnderIt(gap) }, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        ClosesOnEscape(close)
        Popover(modifier) { ScrollColumn(content = content) }
    }
}

/** Under what opened it, or over it where the window has no room there, and within the window. */
private class UnderIt(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val under = anchorBounds.bottom + gap
        val top = if (under + popupContentSize.height <= windowSize.height) under else anchorBounds.top - gap - popupContentSize.height
        val left = anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width)
        return IntOffset(left.coerceAtLeast(0), top.coerceAtLeast(0))
    }
}

private val POPOVER_GAP = 4.dp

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
