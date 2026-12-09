package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.isycat.editormodule.extension.PanelSide
import dittocad.ui.PANEL
import dittocad.ui.PANEL_TITLE
import dittocad.ui.Panel
import dittocad.ui.get
import dittocad.ui.set

internal const val FLOAT_PANEL_CHECK = "float-panel"

/**
 * `float-panel` (milestone M2, floating panels): the Elements panel's title clicked folds it and clicked again opens it;
 * its title dragged to the middle of the model view, it floats there, drawn under the pointer; dragged to the window's
 * right edge, it docks at the right; dragged back to the left edge, it docks at the left. Its place is put back as it was.
 */
internal fun UiRun.floatPanel(): String {
    val panel = Panel.ELEMENTS
    val was = step("where the Elements panel is") { workspace.panels[panel] }
    try {
        clickAt(title(panel).center, "the Elements panel's title")
        if (!settles("the panel folded") { workspace.panels[panel].collapsed }) fail("$name: a click on Elements' title did not fold it")
        clickAt(title(panel).center, "the Elements panel's title again")
        if (!settles("the panel opened") {
                !workspace.panels[panel].collapsed
            }
        ) {
            fail("$name: a second click on Elements' title did not open it")
        }
        val view = modelViewBounds()
        val middle = view.center
        clickAt(title(panel).center, "Elements' title, carried to the middle", dragTo = middle)
        if (!settles("the panel floating") { workspace.panels[panel].at != null }) {
            fail("$name: Elements let go in the middle of the view is at ${workspace.panels[panel]}, not floating")
        }
        if (!settles("the panel drawn where it was let go") { framed(panel).contains(middle) }) {
            fail("$name: Elements let go at $middle floats drawn over ${framed(panel)}")
        }
        dockAt(panel, Offset(view.right - EDGE_IN, view.center.y), PanelSide.RIGHT)
        dockAt(panel, Offset(view.left + EDGE_IN, view.center.y), PanelSide.LEFT)
    } finally {
        step("Elements put back where it was") { workspace.panels[panel] = was }
    }
    return "Elements folded and opened by its title; carried to the middle it floats there; carried to each edge it docks there"
}

/** [panel]'s title carried to [at], near an edge: it docks at [side], floating no more. */
private fun UiRun.dockAt(panel: Panel, at: Offset, side: PanelSide) {
    clickAt(title(panel).center, "Elements' title, carried to the ${side.name.lowercase()} edge", dragTo = at)
    if (!settles("the panel docked ${side.name.lowercase()}") { workspace.panels[panel].let { it.at == null && it.side == side } }) {
        fail("$name: Elements let go at the ${side.name.lowercase()} edge is at ${workspace.panels[panel]}")
    }
}

/** Where [panel]'s title bar is drawn. */
private fun UiRun.title(panel: Panel): Rect =
    step("finding ${panel.title}'s title") { nodesTagged("$PANEL_TITLE:${panel.title}").firstOrNull()?.boundsInRoot }
        ?: fail("$name: no title bar for ${panel.title}")

/** Where [panel] is drawn. */
private fun UiRun.framed(panel: Panel): Rect =
    step("finding ${panel.title}") { nodesTagged("$PANEL:${panel.title}").firstOrNull()?.boundsInRoot } ?: Rect.Zero

/** How far inside the model view's edge a panel is let go to dock there. */
private const val EDGE_IN = 12f
