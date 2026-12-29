package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import dittocad.kernel.math.Vec2
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import dittocad.ui.ADD_FROM_VIEW
import dittocad.ui.DRAWING_SHEET
import dittocad.ui.DrawingCommands
import dittocad.ui.SHOW_HIDDEN_EDGES
import dittocad.ui.SWITCH_FIELD
import dittocad.ui.Session
import dittocad.ui.SheetToScreen
import dittocad.ui.Tab
import dittocad.ui.VIEW_LIST
import dittocad.ui.drawn
import dittocad.ui.nameOf
import java.awt.event.KeyEvent

internal const val DRAWING_VIEWS_CHECK = "drawing-views"
internal const val DRAWING_SECTION_CHECK = "drawing-section"
internal const val DRAWING_DETAIL_CHECK = "drawing-detail"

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
    if (!drawn(pictured("the frame of the drawing"))) fail("$name: the drawing's tab shows nothing")
    ctrlHeld = true
    key(KeyEvent.VK_Z, what = "Ctrl+Z in the drawing's tab")
    ctrlHeld = false
    if (!settles("the drawing undone") {
            id !in session.document.drawingsById
        }
    ) {
        fail("$name: Ctrl+Z left the drawing in the document")
    }
    return "a new drawing of a box opened in its tab with its $VIEWS views drawn; Ctrl+Z took it back"
}

/**
 * `drawing-section` (drawings, early post-MVP): a new document's box, New drawing. Its first view's row clicked in the
 * drawing's panel, then Section in the menu of its panel's plus: a section view of it is added and drawn, nothing wrong. The first view picked again,
 * its Show hidden edges switch in the drawing's inspector, on as a view starts, clicked: off.
 */
internal fun UiRun.drawingSection(): String {
    val (session, _) = boxDocument()
    if (!step("New drawing") { workspace.runCommand(DrawingCommands.NEW_DRAWING) }) fail("$name: New drawing is not offered")
    val id = step("the drawing") { session.document.drawings.lastOrNull()?.id } ?: fail("$name: New drawing made no drawing")
    if (!settles("the views made") { session.drawn(id)?.drawn?.views?.size == VIEWS }) fail("$name: the drawing made no views")
    val first = step("the first view") { session.document.drawingsById.getValue(id).views.first() }
    fun pickFirst() {
        val row = standing("the first view's row") { boundsOfText(VIEW_LIST, nameOf(first)) }
            ?: fail("$name: the drawing's panel lists no row for its first view")
        clickAt(row.center, "the first view's row")
    }
    pickFirst()
    addFromView(SECTION)
    if (!settles("the section drawn") {
            session.drawn(id)?.drawn?.views?.size == VIEWS + 1 &&
                session.document.drawingsById.getValue(id).views.last().kind is ViewKind.Section
        }
    ) {
        fail("$name: $SECTION added ${session.document.drawingsById.getValue(id).views.last().kind}")
    }
    val problems = step("the drawing's problems") { session.drawn(id)?.drawn?.problems.orEmpty() }
    if (problems.isNotEmpty()) fail("$name: with its section the drawing says $problems")
    pickFirst()
    fun hidden() = step("the first view's hidden edges") { session.document.drawingsById.getValue(id).views.first().hiddenEdges }
    val was = hidden()
    val switch = step("the switch") { nodesTagged("$SWITCH_FIELD:$SHOW_HIDDEN_EDGES").firstOrNull()?.boundsInRoot }
        ?: fail("$name: a view picked has no $SHOW_HIDDEN_EDGES switch")
    clickAt(switch.center, SHOW_HIDDEN_EDGES)
    if (!settles("hidden edges switched") { hidden() != was }) fail("$name: $SHOW_HIDDEN_EDGES clicked left it $was")
    step("the box's tab in front") { workspace.show(Tab.Part(session)) }
    return "a box's drawing took a section of its first view, drawn with nothing wrong; $SHOW_HIDDEN_EDGES switched it " +
        "from $was to ${!was}"
}

/** The plus of the picked view's panel clicked, and [what] in its menu. */
private fun UiRun.addFromView(what: String) {
    val plus = { nodesTagged(ADD_FROM_VIEW).firstOrNull()?.boundsInRoot }
    if (!settles("the view's plus") { plus() != null }) fail("$name: a view picked has no plus")
    clickAt(step("finding the plus") { checkNotNull(plus()) }.center, "the view's plus")
    val menu = "$ADD_FROM_VIEW-menu"
    if (!settles("the plus's menu") { menuRow(menu, what) != null }) fail("$name: a view picked offers no $what")
    clickAt(step("finding $what") { checkNotNull(menuRow(menu, what)) }.center, what)
}

/**
 * `drawing-detail` (drawings, early post-MVP): a new document's box, New drawing. Its first view's row clicked, then
 * Detail in the menu of its panel's plus and a click on the middle of the view on the sheet: a detail of it is added and
 * drawn, nothing wrong. Picking switched to Dimensions and a straight edge of the first view clicked on the sheet at
 * its middle: a dimension of its length is added and drawn, nothing wrong.
 */
internal fun UiRun.drawingDetail(): String {
    val (session, _) = boxDocument()
    if (!step("New drawing") { workspace.runCommand(DrawingCommands.NEW_DRAWING) }) fail("$name: New drawing is not offered")
    val id = step("the drawing") { session.document.drawings.lastOrNull()?.id } ?: fail("$name: New drawing made no drawing")
    if (!settles("the views made") { session.drawn(id)?.drawn?.views?.size == VIEWS }) fail("$name: the drawing made no views")
    val tab = Tab.Drawing(session, id)
    val first = step("the first view") { session.document.drawingsById.getValue(id).views.first() }
    val row = standing("the first view's row") { boundsOfText(VIEW_LIST, nameOf(first)) }
        ?: fail("$name: the drawing's panel lists no row for its first view")
    clickAt(row.center, "the first view's row")
    addFromView(DETAIL)
    if (!step("placing a detail") { workspace.drawingEditors.of(tab).placingDetail }) fail("$name: $DETAIL clicked is not placing a detail")
    val middle = step("the middle of the first view") {
        val view = session.drawn(id)?.drawn?.views?.firstOrNull { it.view.id == first.id } ?: fail("$name: the first view is not drawn")
        val (low, high) = view.extent
        onScreen(session, tab, (low + high) * HALF)
    }
    clickAt(middle, "the middle of the first view")
    if (!settles("the detail drawn") {
            session.drawn(id)?.drawn?.views?.size == VIEWS + 1 &&
                session.document.drawingsById.getValue(id).views.last().kind is ViewKind.Detail
        }
    ) {
        fail("$name: the click on the view added ${session.document.drawingsById.getValue(id).views.last().kind}")
    }
    session.drawn(id)?.drawn?.problems.orEmpty().takeIf { it.isNotEmpty() }?.let { fail("$name: with its detail the drawing says $it") }
    dimensionOfEdge(session, tab, first.id)
    step("the box's tab in front") { workspace.show(Tab.Part(session)) }
    return "a box's drawing took a detail of its first view where the view was clicked, and a dimension of an edge clicked " +
        "at its middle with Picking on $DIMENSIONS, each drawn with nothing wrong"
}

/** Picking switched to Dimensions in drawing [tab], then a straight edge of view [first] clicked: one dimension drawn. */
private fun UiRun.dimensionOfEdge(session: Session, tab: Tab.Drawing, first: ViewId) {
    val id = tab.drawing
    val pill = step(DIMENSIONS) {
        nodes.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == DIMENSIONS } }?.boundsInRoot
    } ?: fail("$name: the drawing offers no $DIMENSIONS picking")
    clickAt(pill.center, "Picking: $DIMENSIONS")
    if (!step("picking dimensions") {
            workspace.drawingEditors.of(tab).measuring
        }
    ) {
        fail("$name: Picking: $DIMENSIONS clicked left it picking views")
    }
    val edge = step("a straight edge of the first view") {
        val view = session.drawn(id)?.drawn?.views?.firstOrNull { it.view.id == first } ?: fail("$name: the first view is not drawn")
        val straight = view.shown.picks.straights.maxByOrNull { it.from.distanceTo(it.to) }
            ?: fail("$name: the first view has no straight edge to pick")
        onScreen(session, tab, view.onSheet((straight.from + straight.to) * HALF))
    }
    clickAt(edge, "a straight edge of the first view")
    if (!settles("the dimension drawn") {
            session.document.drawingsById.getValue(id).dimensions.size == 1 && session.drawn(id)?.drawn?.dimensions?.size == 1
        }
    ) {
        fail("$name: the click on an edge made ${session.document.drawingsById.getValue(id).dimensions.size} dimensions")
    }
    session.drawn(id)?.drawn?.problems.orEmpty().takeIf { it.isNotEmpty() }?.let { fail("$name: with its dimension the drawing says $it") }
}

/** Where [at], a point on drawing [tab]'s sheet in millimetres, is in the window, as the sheet is framed now. */
private fun UiRun.onScreen(session: Session, tab: Tab.Drawing, at: Vec2): Offset {
    val canvas = nodesTagged(DRAWING_SHEET).firstOrNull()?.boundsInRoot ?: fail("$name: the drawing's sheet is not shown")
    val picture = session.drawn(tab.drawing)?.picture ?: fail("$name: the drawing's sheet is not made")
    val map =
        SheetToScreen(
            picture.width,
            picture.height,
            IntSize(canvas.width.toInt(), canvas.height.toInt()),
            workspace.drawingEditors.of(tab).framing,
        )
    return canvas.topLeft + map.screen(at)
}

private const val VIEWS = 4
private const val SECTION = "Section"
private const val DETAIL = "Detail"
private const val DIMENSIONS = "Dimensions"
private const val HALF = 0.5
