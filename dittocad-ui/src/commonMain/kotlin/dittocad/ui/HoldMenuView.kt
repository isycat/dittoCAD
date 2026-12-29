package dittocad.ui

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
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
    val gap = with(LocalDensity.current) { HOLD_MENU_GAP.roundToPx() }
    // The keyboard stays the window's, whose keys the menu goes by ([HoldMenus.keys]).
    Popup(remember(gap) { OverIt(gap) }, onDismissRequest = menus::close) {
        ClosesOnEscape(menus::close)
        MenuChoices(
            holdMenuOf(workspace, tool) { menus.run(workspace, it) },
            menus.lit,
            Modifier.testTag(HOLD_MENU),
            menus::light,
        )
    }
}

/** Over the middle of what opened it, or under it where the window has no room there. */
private class OverIt(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val over = anchorBounds.top - gap - popupContentSize.height
        val left = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2).coerceAtMost(
            windowSize.width - popupContentSize.width,
        )
        return IntOffset(left.coerceAtLeast(0), if (over >= 0) over else anchorBounds.bottom + gap)
    }
}

private val HOLD_MENU_GAP = 10.dp
