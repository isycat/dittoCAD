package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.APP_ROOT
import dittocad.ui.Commands
import dittocad.ui.HOLD_MENU
import dittocad.ui.INSTANCE
import dittocad.ui.PART_MATERIAL
import dittocad.ui.PART_ROW
import dittocad.ui.RowCommands
import dittocad.ui.SELECTION_ACTIONS
import dittocad.ui.SKETCH_BAR
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchTool
import dittocad.ui.Tab
import dittocad.ui.VOLUME_ROW
import dittocad.ui.lookIn
import dittocad.ui.newSketch
import java.awt.event.KeyEvent

internal const val MENUS_FIT_CHECK = "menus-fit"

/**
 * `menus-fit` (owner reports 597, 599, 600, 601, 603, 612: each command where it belongs): a new document's box.
 * Its part picked, the action bar holds neither Material, Copy as instance nor Rename, and a right click on the part's
 * row lists all three. The box picked, neither the bar nor its row's menu holds Move up or Move down. On the home tab,
 * Ctrl+Space lists none of Undo, Redo, Save, Export, Add part or Close tab. In a sketch, a right click on the circle tool
 * opens its hold menu and takes no tool.
 */
internal fun UiRun.menusFit(): String {
    val before = workspace.shown
    val (session, _) = boxDocument()
    step("the part picked") { session.view.select(Selection.Part(session.active)) }
    val inspectorSets = listOf(PART_MATERIAL, INSTANCE, Commands.RENAME)
    barHoldsNone(inspectorSets, "the part picked")
    val partMenu = menuOn(rowTagged(PART_ROW, session.part.name), "the part's row")
    val missing = inspectorSets.map(::titleOf).filter { it !in partMenu }
    if (missing.isNotEmpty()) fail("$name: the part's menu lacks $missing: $partMenu")
    step("the box picked") { session.view.select(Selection.Feature(session.part.features.first().id)) }
    val keysOnly = listOf(RowCommands.MOVE_UP, RowCommands.MOVE_DOWN)
    barHoldsNone(keysOnly, "the box picked")
    val boxMenu = menuOn(rowTagged(VOLUME_ROW, session.part.features.first().name), "the box's row")
    val onMenu = keysOnly.map(::titleOf).filter { it in boxMenu }
    if (onMenu.isNotEmpty()) fail("$name: the box's menu holds $onMenu, which are keys only")
    homePalette()
    holdMarkRightClicked(session)
    step("the run's model in front") { workspace.show(before) }
    return "the bar holds nothing the inspector sets, nor Copy as instance, nor Move up; the menus hold what fits; the home " +
        "tab's palette lists nothing it cannot run; a right click on a held tool opens its menu"
}

/** The action bar shows no button for any of [ids], with [what]. */
private fun UiRun.barHoldsNone(ids: List<String>, what: String) {
    settles("the bar for $what") { nodesTagged(SELECTION_ACTIONS).isNotEmpty() }
    val bar = step("the bar's buttons") {
        nodesTagged(SELECTION_ACTIONS).mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }
    }
    val there = ids.map(::titleOf).filter { title -> bar.any { it.startsWith(title) } }
    if (there.isNotEmpty()) fail("$name: with $what the bar holds $there: $bar")
}

/** The texts of the layer a right click on [row] opens, its menu, closed after. */
private fun UiRun.menuOn(row: Rect, what: String): Set<String> {
    val layers = step("the layers shown") { textsByLayer.keys }
    fun opened() = textsByLayer.filterKeys { it !in layers }.values.flatten().toSet()
    clickAt(row.center, "$what, with the right button", PointerButton.Secondary)
    if (!settles("$what's menu open") { opened().isNotEmpty() }) fail("$name: a right click on $what opened no menu")
    val menu = step("$what's menu") { opened() }
    // Closed as Escape closes it where the window has the keyboard: the check's keys reach no popup's own layer.
    if (!step("closing the menu") { workspace.popups.closeNewest() }) fail("$name: $what's menu did not close")
    return menu
}

/** On the home tab, Ctrl+Space: the palette lists nothing that cannot run there. */
private fun UiRun.homePalette() {
    step("the home tab") { workspace.show(Tab.Start) }
    val window = step("the window") { nodesTagged(APP_ROOT).first().boundsInRoot }
    clickAt(Offset(window.left + window.width * BLANK_SHARE, window.bottom - window.height * BLANK_SHARE), "the home tab's blank foot")
    val layers = step("the layers shown") { textsByLayer.keys }
    ctrlHeld = true
    key(KeyEvent.VK_SPACE, ' ', "Ctrl+Space on the home tab")
    ctrlHeld = false
    if (!settles("the palette open") { workspace.paletteOpen }) fail("$name: Ctrl+Space on the home tab opened no palette")
    val listed = step("the palette's rows") { textsByLayer.filterKeys { it !in layers }.values.flatten().toSet() }
    if (listed.isEmpty()) fail("$name: the home tab's palette shows nothing")
    val never = listOf(Commands.UNDO, Commands.REDO, Commands.SAVE, Commands.EXPORT, Commands.ADD_PART, Commands.CLOSE_TAB)
    val wrong = never.map(::titleOf).filter { it in listed }
    key(KeyEvent.VK_ESCAPE, what = "Escape, the palette closed")
    if (wrong.isNotEmpty()) fail("$name: the home tab's palette lists $wrong, among ${listed.joinToString(" | ")}")
    if (!settles("the palette closed") { !workspace.paletteOpen }) fail("$name: Escape left the palette open")
}

/** In a new sketch, a right click on the circle tool, which has a hold menu: its menu opens and no tool is taken. */
private fun UiRun.holdMarkRightClicked(session: Session) {
    step("back on the box, a new sketch") {
        workspace.show(Tab.Part(session))
        session.newSketch()
    }
    val circle = step("the circle tool's name") { SketchTool.CIRCLE.title }
    fun button() = nodesTagged(SKETCH_BAR).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith(circle) } == true
    }?.boundsInRoot
    if (!settles("the circle tool on the bar") { button() != null }) fail("$name: no circle tool on the sketch bar")
    val at = step("the circle tool") { button()!!.center }
    val tool = step("the tool taken") { session.view.sketch.tool }
    clickAt(at, "the circle tool, with the right button", PointerButton.Secondary)
    if (!settles("its hold menu open") { workspace.holdMenus.open != null && nodesTagged(HOLD_MENU).isNotEmpty() }) {
        fail("$name: a right click on the circle tool opened no hold menu")
    }
    if (step("the tool taken") { session.view.sketch.tool } != tool) fail("$name: a right click on the circle tool took a tool")
    step("closing the menu and the sketch") {
        workspace.holdMenus.close()
        session.view.sketch.open(null)
    }
}

/** The row tagged [tag] that shows [text]. */
private fun UiRun.rowTagged(tag: String, text: String): Rect = step("finding $text's row") {
    nodesTagged(tag, prefix = true).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.TestTag) == tag && under(node).any { textOf(it) == text }
    }?.boundsInRoot
} ?: fail("$name: no row $text")

private fun UiRun.titleOf(id: String): String = step("$id's title") {
    workspace.commandsById.getValue(id).lookIn(workspace).title
}

private fun under(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::under)

private fun textOf(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

private const val BLANK_SHARE = 0.03f
