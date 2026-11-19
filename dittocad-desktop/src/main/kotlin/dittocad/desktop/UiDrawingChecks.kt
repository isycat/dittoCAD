package dittocad.desktop

import dittocad.ui.DrawingCommands
import dittocad.ui.Tab
import dittocad.ui.drawn
import java.awt.event.KeyEvent

internal const val DRAWING_VIEWS_CHECK = "drawing-views"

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

private const val VIEWS = 4
