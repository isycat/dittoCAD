package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.isycat.compose.ditto.Edge
import dittocad.ui.Panel
import dittocad.ui.bounds
import dittocad.ui.folded

internal const val FLOAT_PANEL_CHECK = "float-panel"

/**
 * `float-panel` (milestone M2, floating panels): a click on the Elements panel's heading folds it and another opens it;
 * its heading dragged to the middle of the model view, it floats there, drawn under the pointer; dragged to the window's
 * right edge, it docks at the right; dragged back to the left edge, it docks at the left. The panels are put back as they were.
 */
internal fun UiRun.floatPanel(): String {
    val panel = Panel.ELEMENTS
    val panels = workspace.panels
    try {
        clickAt(heading(panel), "the Elements panel's heading")
        if (!settles("the panel folded") { panels.folded(panel) }) fail("$name: a click on Elements' heading did not fold it")
        clickAt(heading(panel), "the Elements panel's heading again")
        if (!settles("the panel opened") { !panels.folded(panel) }) fail("$name: a click on Elements' heading did not open it again")
        val view = modelViewBounds()
        val middle = view.center
        clickAt(heading(panel), "Elements' heading, carried to the middle", dragTo = middle)
        if (!settles("the panel floating") { sideOf(panel) == null }) {
            fail("$name: Elements let go in the middle of the view is at the ${sideOf(panel)}, not floating")
        }
        if (!settles("the panel drawn where it was let go") { framed(panel).contains(middle) }) {
            fail("$name: Elements let go at $middle floats drawn over ${framed(panel)}")
        }
        dockAt(panel, Offset(view.right - EDGE_IN, view.center.y), Edge.Right)
        dockAt(panel, Offset(view.left + EDGE_IN, view.center.y), Edge.Left)
    } finally {
        step("the panels put back") { panels.putBack() }
    }
    return "Elements folded and opened by its heading; carried to the middle it floats there; carried to each edge it docks there"
}

/** [panel]'s heading carried to [at], near an edge: it docks at [side], floating no more. */
private fun UiRun.dockAt(panel: Panel, at: Offset, side: Edge) {
    clickAt(heading(panel), "Elements' heading, carried to the ${side.name.lowercase()} edge", dragTo = at)
    if (!settles("the panel docked ${side.name.lowercase()}") { sideOf(panel) == side }) {
        fail("$name: Elements let go at the ${side.name.lowercase()} edge is at the ${sideOf(panel)}")
    }
}

/** The column [panel] stands in; null while it floats. */
private fun UiRun.sideOf(panel: Panel): Edge? = Edge.entries.firstOrNull { workspace.panels.docked(it, listOf(panel.key)) }

/** The middle of the name in [panel]'s heading. */
private fun UiRun.heading(panel: Panel): Offset =
    standing("$panel") { framed(panel).takeIf { it != Rect.Zero } }?.let { it.topLeft + Offset(NAME_IN, NAME_DOWN) }
        ?: fail("$name: $panel does not show")

/** Where [panel] is drawn. */
private fun UiRun.framed(panel: Panel): Rect = step("finding $panel") { workspace.panels.bounds(panel) } ?: Rect.Zero

/** How far inside the model view's edge a panel is let go to dock there. */
private const val EDGE_IN = 12f

private const val NAME_IN = 50f
private const val NAME_DOWN = 18f
