package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.ui.CONFLICT_ROW
import dittocad.ui.ConstraintKind
import dittocad.ui.FREE_ROW
import dittocad.ui.FULLY_DEFINE
import dittocad.ui.SKETCH_FREEDOM
import dittocad.ui.SketchCommands
import dittocad.ui.SketchItem
import dittocad.ui.change
import dittocad.ui.newDocument
import dittocad.ui.openSketch
import java.awt.event.KeyEvent

internal const val SKETCH_FREEDOM_CHECK = "sketch-freedom"

/**
 * `sketch-freedom` (M3, constraints with their freedom shown, over-constrained sets explained): a new document's sketch
 * of one sloping line, opened. Its inspector says 4 free; clicked, it lists what can move; Escape closes the list. Fully
 * define clicked: Fully defined. The line picked and Level: Over-constrained, said in its inspector; clicked, it lists
 * the constraints that cannot all hold, and Delete on the last of them leaves it Fully defined again, the line level. The run's model
 * is in front again.
 */
internal fun UiRun.sketchFreedom(): String {
    val model = workspace.shown
    val (session, sketch) = step("a new document with a sketch of one sloping line, opened") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (pointed, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (ended, end) = pointed.addingPoint(LENGTH, RISE)
        val (part, sketch) = session.part.adding(SLOPE, SketchFeature(ended.addingCurve { SketchCurve.Line(it, start, end) }.first))
        session.change(part)
        session.openSketch(sketch)
        session to sketch
    }
    settled(session, "the sketch made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    if (!settles("the freedom said") {
            said() == FOUR_FREE
        }
    ) {
        fail("$name: the sketch's inspector says ${said()}, not $FOUR_FREE")
    }
    clickAt(freedom().center, "\"$FOUR_FREE\"")
    if (!settles("what can move listed") { nodesTagged(FREE_ROW, prefix = true).size >= 2 }) {
        fail("$name: \"$FOUR_FREE\" clicked listed ${nodesTagged(FREE_ROW, prefix = true).size} things that can move, not both points")
    }
    key(KeyEvent.VK_ESCAPE, what = "Escape, the list closed")
    if (!settles("the list closed") { nodesTagged(FREE_ROW).isEmpty() }) fail("$name: Escape left the list of what can move open")
    val define =
        step(FULLY_DEFINE) { controlNamed(FULLY_DEFINE) } ?: fail("$name: the sketch offers no $FULLY_DEFINE")
    clickAt(define.center, FULLY_DEFINE)
    if (!settles("fully defined") { said() == FULLY_DEFINED }) fail("$name: $FULLY_DEFINE clicked left it saying ${said()}")
    val line = step("the line") { (session.part.feature(sketch).definition as SketchFeature).sketch.curves.single().id }
    step("picking the line") { session.view.sketch.pick(SketchItem.Curve(line), adding = false) }
    if (!step("Level") { workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL)) }) {
        fail("$name: Level is not offered for the line picked")
    }
    if (!settles("over-constrained said") { said().startsWith(OVER) }) fail("$name: a level fully defined sloping line says ${said()}")
    clickAt(freedom().center, "\"${said()}\"")
    if (!settles("the constraints listed") { nodesTagged(CONFLICT_ROW).isNotEmpty() }) {
        fail("$name: \"${said()}\" clicked listed no constraints that cannot all hold")
    }
    val conflicting = step("the constraints listed") { nodesTagged(CONFLICT_ROW, prefix = true).size }
    val delete = step("the last one's Delete") {
        nodesTagged(CONFLICT_ROW, prefix = true).last().let { row -> within(row).firstOrNull { textIn(it) == DELETE }?.boundsInRoot }
    } ?: fail("$name: the constraints listed offer no $DELETE")
    clickAt(delete.center, "$DELETE on the last listed")
    if (!settles("fully defined again") { said() == FULLY_DEFINED }) fail("$name: one deleted left it saying ${said()}")
    step("closing the sketch, the run's model in front") {
        session.view.sketch.open(null)
        workspace.show(model)
    }
    return "a sloping line's sketch said $FOUR_FREE and listed its points; $FULLY_DEFINE made it $FULLY_DEFINED; " +
        "Level said $OVER and listed $conflicting constraints; one deleted left it $FULLY_DEFINED"
}

/** What the open sketch's inspector says of how defined it is. */
private fun UiRun.said(): String = step("how defined the sketch is said") {
    nodesTagged(SKETCH_FREEDOM).firstOrNull()?.let { node -> within(node).firstNotNullOfOrNull(::textIn) }.orEmpty()
}

private fun UiRun.freedom(): Rect = step("the sketch's freedom") { nodesTagged(SKETCH_FREEDOM).firstOrNull()?.boundsInRoot }
    ?: fail("$name: the sketch's inspector says nothing of how defined it is")

private const val SLOPE = "slope"
private const val LENGTH = 30.0
private const val RISE = 10.0
private const val FOUR_FREE = "4 free"
private const val FULLY_DEFINED = "Fully defined"
private const val OVER = "Over-constrained"
private const val DELETE = "Delete"
