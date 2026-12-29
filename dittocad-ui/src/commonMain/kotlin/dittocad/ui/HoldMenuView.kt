package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.MenuChoices
import com.isycat.compose.ditto.MenuItem

/** Marks a tool's hold menu opened by its key. */
const val HOLD_MENU = "hold-menu"

/** [tool]'s ways as its menu lists them, each with its letter at the end and enabled where the selection can use it, [run] when chosen. */
internal fun holdMenuOf(workspace: Workspace, tool: HoldTool, run: (Way) -> Unit): List<MenuItem> = workspace.holdRows(tool).map { way ->
    MenuItem(way.title, keys = way.letter.toString(), enabled = workspace.available(way.id)) { run(way) }
}

/** The hold menu a tool's key opened, over the middle of what this stands in. */
@Composable
fun KeyedHoldMenu(workspace: Workspace) {
    val menus = workspace.holdMenus
    val tool = menus.open ?: return
    ClosesOnEscape(menus::close)
    // The keyboard stays the window's, whose keys the menu goes by ([HoldMenus.keys]).
    MenuChoices(
        holdMenuOf(workspace, tool) { menus.run(workspace, it) },
        menus.lit,
        menus::close,
        Modifier.testTag(HOLD_MENU),
        onLit = menus::light,
    )
}
