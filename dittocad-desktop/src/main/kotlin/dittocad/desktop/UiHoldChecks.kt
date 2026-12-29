package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.CONSTRUCT_WAY
import dittocad.ui.HOLD_MENU
import dittocad.ui.HoldTools
import dittocad.ui.Pickables
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.SketchTool
import dittocad.ui.SketchWays
import dittocad.ui.holdRows
import dittocad.ui.newSketch
import java.awt.event.KeyEvent

internal const val HOLD_MENUS = "hold-menus"

/** The line tool's method for a circle's axis, as its row and its Method field name it. */
private const val FROM_CIRCLE = "Line from circle"

/** The line tool's method for two points, as its row and the heads-up place name it. */
private const val FROM_POINTS = "Line from 2 points"

/** The last row of the line tool's hold menu, which opens the tool. */
private const val CREATE_LINE = "Create line from ..."

/**
 * `hold-menus`: the construction and sketch tools' hold menus in the window, as docs/ux-standards.md sections 2 and 3
 * say. In a box's document: L tapped with nothing picked opens the line tool, its Method field shown, and R in it
 * chooses Line from circle; Escape cancels it. Two corners picked, L tapped makes the line between them. The same two
 * corners, the line tool's hold menu shows Line from 2 points and Create line from ..., the last lit. In a new sketch,
 * C held and let go unused shows the circle's hold menu.
 */
internal fun UiRun.holdMenus(): String {
    val (session, _) = boxDocument()
    lineToolByKeys(session)
    val corners = step("two of the box's corners, as a click picks them") {
        Pickables(session.view.shown).vertices.keys.take(2).also { session.view.select(Selection.Vertices(it)) }
    }
    if (corners.size < 2) fail("$name: the box shows ${corners.size} corners")
    val before = step("counting the part's features") { session.part.features.size }
    key(KeyEvent.VK_L, 'l', "L tapped on two corners")
    settled(session, "the line made")
    val made = step("what L made") { session.part.features.size - before to session.view.announced?.name }
    if (made != 1 to FROM_POINTS) fail("$name: L on two corners made ${made.first} features, saying \"${made.second}\"")
    step("undoing the line, the corners picked again") {
        session.undo()
        session.view.select(Selection.Vertices(corners))
    }
    lineMenu()
    circleMenu()
    return "L opens the line tool, R chooses $FROM_CIRCLE; L on two corners makes $FROM_POINTS; " +
        "its hold menu shows $CREATE_LINE first and lit, then $FROM_POINTS; C held and let go unused shows the circle's menu"
}

/** Nothing picked, L opens the line tool with its Method field; R in it chooses Line from circle; Escape cancels it. */
private fun UiRun.lineToolByKeys(session: Session) {
    step("picking nothing") { session.view.select(Selection.Empty) }
    key(KeyEvent.VK_L, 'l', "L tapped with nothing picked")
    val opened = step("the tool open") { session.view.construct?.tool }
    if (opened != HoldTools.LINE) fail("$name: L with nothing picked opened ${opened?.tool}, not the line tool")
    if (!settles("the Method field") { nodesTagged(CONSTRUCT_WAY).isNotEmpty() }) {
        fail("$name: the line tool shows no Method field")
    }
    key(KeyEvent.VK_R, 'r', "R in the line tool")
    val chosen = step("the method chosen") { session.view.construct?.chosen?.title }
    if (chosen != FROM_CIRCLE) fail("$name: R in the line tool chose \"$chosen\", not \"$FROM_CIRCLE\"")
    key(KeyEvent.VK_ESCAPE, what = "Escape in the line tool")
    if (step("the tool after Escape") { session.view.construct } != null) fail("$name: Escape left the line tool open")
}

/** Two corners picked, the line tool's hold menu shows every method and Create line from ..., first and lit. */
private fun UiRun.lineMenu() {
    step("opening the line tool's hold menu") { workspace.holdMenus.open(HoldTools.LINE, workspace) }
    if (!settles("the hold menu") { nodesTagged(HOLD_MENU).isNotEmpty() }) {
        fail("$name: the line tool's hold menu does not show")
    }
    val rows = step("the menu's rows") { workspace.holdRows(HoldTools.LINE).map { it.title } }
    if (FROM_POINTS !in rows || rows.first() != CREATE_LINE) fail("$name: two corners picked, the line's hold menu lists $rows")
    val shown =
        step("the rows shown") {
            rows.filter { row ->
                nodes.any { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                        it.text ==
                            row
                    }
                }
            }
        }
    if (shown != rows) fail("$name: the line's hold menu shows $shown of $rows")
    val lit = step("the row lit") { rows[workspace.holdMenus.lit] }
    if (lit != CREATE_LINE) fail("$name: the line's hold menu lights \"$lit\", not \"$CREATE_LINE\"")
    step("closing the menu") { workspace.holdMenus.close() }
    frame("the frame after the menu closed")
}

/** In a new sketch, C held past the hold time and let go without a circle drawn shows the circle's hold menu. */
private fun UiRun.circleMenu() {
    val session = workspace.front ?: fail("$name: no part open")
    step("picking nothing and opening a new sketch") {
        session.view.select(Selection.Empty)
        session.newSketch()
    }
    frame("the frame of the new sketch")
    val circle = SketchCommands.toolCommand(SketchTool.CIRCLE)
    step("C held past the hold time and let go") {
        val keys = workspace.heldKeys
        keys.down(workspace, "C", circle)
        keys.held?.let { keys.recognise(workspace, it) }
        keys.up(workspace, "C")
    }
    val open = step("the menu open") { workspace.holdMenus.open }
    if (open != SketchWays.of(SketchTool.CIRCLE)) fail("$name: C held and let go unused opened ${open?.tool}, not the circle's menu")
    if (!settles("the circle's hold menu") { nodesTagged(HOLD_MENU).isNotEmpty() }) {
        fail("$name: the circle's hold menu does not show")
    }
    val tool = step("the sketch's tool") { session.view.sketch.tool }
    if (tool != SketchTool.SELECT) fail("$name: C held and let go unused left $tool taken")
    step("closing the menu and the sketch") {
        workspace.holdMenus.close()
        session.view.sketch.open(null)
    }
    frame("the frame after the sketch closed")
}
