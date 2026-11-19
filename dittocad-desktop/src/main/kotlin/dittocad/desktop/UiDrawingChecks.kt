package dittocad.desktop

import dittocad.model.document.ViewKind
import dittocad.ui.DRAWING_INSPECTOR
import dittocad.ui.DrawingCommands
import dittocad.ui.SHOW_HIDDEN_EDGES
import dittocad.ui.SWITCH_FIELD
import dittocad.ui.Tab
import dittocad.ui.VIEW_ROW
import dittocad.ui.drawn
import java.awt.event.KeyEvent

internal const val DRAWING_VIEWS_CHECK = "drawing-views"
internal const val DRAWING_SECTION_CHECK = "drawing-section"

/**
 * `drawing-views` (drawings, early post-MVP): a new document's box, New drawing: the drawing opens in its own tab with
 * the front, top, side and isometric views of the box, nothing wrong, and is drawn on the window. Ctrl+Z in its tab
 * takes the drawing back out of the document.
 */
internal fun UiRun.drawingViews(): String {
    val (session, _) = boxDocument()
    if (!step("New drawing") { workspace.runCommand(DrawingCommands.NEW_DRAWING) }) fail("$name: New drawing is not offered")
    val id = step("the drawing") { session.document.drawings.lastOrNull()?.id } ?: fail("$name: New drawing made no drawing")
    if (step("the tab in front") { workspace.shown } !=
        Tab.Drawing(session, id)
    ) {
        fail("$name: the new drawing's tab is not in front: ${workspace.shown}")
    }
    if (!settles("the views made") { session.drawn(id)?.drawn?.views?.size == VIEWS }) {
        fail("$name: the drawing made ${session.drawn(id)?.drawn?.views?.size} views, not $VIEWS")
    }
    val problems = step("the drawing's problems") { session.drawn(id)?.drawn?.problems.orEmpty() }
    if (problems.isNotEmpty()) fail("$name: the drawing says $problems")
    if (!drawn(frame("the frame of the drawing"))) fail("$name: the drawing's tab shows nothing")
    ctrlHeld = true
    key(KeyEvent.VK_Z, what = "Ctrl+Z in the drawing's tab")
    ctrlHeld = false
    if (!settles("the drawing undone") {
            session.document.drawings.none { it.id == id }
        }
    ) {
        fail("$name: Ctrl+Z left the drawing in the document")
    }
    return "a new drawing of a box opened in its tab with its $VIEWS views drawn; Ctrl+Z took it back"
}

/**
 * `drawing-section` (drawings, early post-MVP): a new document's box, New drawing. Its first view's row clicked in the
 * drawing's panel, then Section in its inspector: a section view of it is added and drawn, nothing wrong. The first view picked again,
 * its Show hidden edges switch in the drawing's inspector, on as a view starts, clicked: off.
 */
internal fun UiRun.drawingSection(): String {
    val (session, _) = boxDocument()
    if (!step("New drawing") { workspace.runCommand(DrawingCommands.NEW_DRAWING) }) fail("$name: New drawing is not offered")
    val id = step("the drawing") { session.document.drawings.lastOrNull()?.id } ?: fail("$name: New drawing made no drawing")
    if (!settles("the views made") { session.drawn(id)?.drawn?.views?.size == VIEWS }) fail("$name: the drawing made no views")
    val first = step("the first view") { session.document.drawings.single { it.id == id }.views.first().id }
    fun pickFirst() {
        val row = step("the first view's row") { nodesTagged("$VIEW_ROW:$first").firstOrNull()?.boundsInRoot }
            ?: fail("$name: the drawing's panel lists no row for its first view")
        clickAt(row.center, "the first view's row")
    }
    pickFirst()
    if (!settles("$SECTION offered") { boundsOfText(DRAWING_INSPECTOR, SECTION) != null }) fail("$name: a view picked offers no $SECTION")
    val section = step("Section") { boundsOfText(DRAWING_INSPECTOR, SECTION) } ?: fail("$name: $SECTION went")
    clickAt(section.center, SECTION)
    if (!settles("the section drawn") {
            session.drawn(id)?.drawn?.views?.size == VIEWS + 1 &&
                session.document.drawings.single { it.id == id }.views.last().kind is ViewKind.Section
        }
    ) {
        fail("$name: $SECTION added ${session.document.drawings.single { it.id == id }.views.last().kind}")
    }
    val problems = step("the drawing's problems") { session.drawn(id)?.drawn?.problems.orEmpty() }
    if (problems.isNotEmpty()) fail("$name: with its section the drawing says $problems")
    pickFirst()
    fun hidden() = step("the first view's hidden edges") { session.document.drawings.single { it.id == id }.views.first().hiddenEdges }
    val was = hidden()
    val switch = step("the switch") { nodesTagged("$SWITCH_FIELD:$SHOW_HIDDEN_EDGES").firstOrNull()?.boundsInRoot }
        ?: fail("$name: a view picked has no $SHOW_HIDDEN_EDGES switch")
    clickAt(switch.center, SHOW_HIDDEN_EDGES)
    if (!settles("hidden edges switched") { hidden() != was }) fail("$name: $SHOW_HIDDEN_EDGES clicked left it $was")
    step("the box's tab in front") { workspace.show(Tab.Part(session)) }
    return "a box's drawing took a section of its first view, drawn with nothing wrong; $SHOW_HIDDEN_EDGES switched it " +
        "from $was to ${!was}"
}

private const val VIEWS = 4
private const val SECTION = "Section"
