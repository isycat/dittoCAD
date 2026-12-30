package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import com.isycat.compose.ditto.SketchHandle
import com.isycat.compose.ditto.SketchHandleActions
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera

/**
 * The handle of what is picked in [sketch], seen through [screen]: a bar on the middle of one edge, along it, or four
 * arrows at the middle of the bounds of several things. None while a tool draws, a constraint waits for its
 * picks or a size is typed, for a point alone (it shows the ways it can move instead), nor where nothing picked can move.
 */
internal fun chosenHandle(mode: SketchMode, sketch: SketchDefinition, solved: SolvedSketch, screen: (Vec2) -> Offset?): SketchHandle? {
    val idle = mode.tool == SketchTool.SELECT && mode.placed.isEmpty() && mode.arming == null && mode.sizeInput == null
    val picked = mode.picked.filter { it is SketchItem.Point || it is SketchItem.Curve || it is SketchItem.Text }
    val moves = idle && picked.isNotEmpty() && picked.singleOrNull() !is SketchItem.Point &&
        pointsMoved(picked, sketch).any { it in solved.freedom.points }
    if (!moves) return null
    val edge = (picked.singleOrNull() as? SketchItem.Curve)?.let { sketch.curvesById[it.id] }
    return if (edge != null) {
        edgeHandle(curvePoints(edge, solved).mapNotNull(screen))
    } else {
        wholeHandle(picked.flatMap { item -> placesOf(item, sketch, solved) }.mapNotNull(screen))
    }
}

/** The four arrows' place among [seen], on the screen: the middle of their bounds. */
private fun wholeHandle(seen: List<Offset>): SketchHandle.Whole? = seen.takeIf { it.isNotEmpty() }?.let {
    SketchHandle.Whole(Offset(it.minOf { p -> p.x } + it.maxOf { p -> p.x }, it.minOf { p -> p.y } + it.maxOf { p -> p.y }) / 2f)
}

/** The points a drag of [items] moves: a point, all a curve's points, a text's anchor; never the origin. */
internal fun pointsMoved(items: List<SketchItem>, sketch: SketchDefinition): List<SketchPointId> = items.flatMap { item ->
    when (item) {
        is SketchItem.Point -> listOf(item.id)
        is SketchItem.Curve -> sketch.curvesById[item.id]?.points.orEmpty()
        is SketchItem.Text -> listOfNotNull(sketch.textOf(item.id)?.anchor)
        else -> emptyList()
    }
}.distinct().filter { it != SketchPointId.ORIGIN }

/** Where [item] lies on its sketch's plane: a point's place, a curve's run, a text's anchor. */
private fun placesOf(item: SketchItem, sketch: SketchDefinition, solved: SolvedSketch): List<Vec2> = when (item) {
    is SketchItem.Point -> listOfNotNull(solved.geometry.points[item.id])
    is SketchItem.Curve -> sketch.curvesById[item.id]?.let { curvePoints(it, solved) }.orEmpty()
    is SketchItem.Text -> listOfNotNull(sketch.textOf(item.id)?.anchor?.let(solved.geometry.points::get))
    else -> emptyList()
}

/** The bar's place on an edge run through [run] on the screen: halfway along it, along the piece it is on there. */
private fun edgeHandle(run: List<Offset>): SketchHandle.Edge? {
    val pieces = run.zipWithNext().filter { (a, b) -> a != b }
    val lengths = pieces.map { (a, b) -> (b - a).getDistance() }
    val length = lengths.sum().takeIf { it > 0f } ?: return null
    val upTo = lengths.runningReduce(Float::plus)
    val index = upTo.indexOfFirst { it >= length / 2 }.takeIf { it >= 0 } ?: pieces.lastIndex
    val (a, b) = pieces[index]
    val along = (b - a) / lengths[index]
    return SketchHandle.Edge(a + along * (length / 2 - (upTo[index] - lengths[index])), along, length)
}

/**
 * What the handle of what is picked does, each place the pointer's on the view: a drag moves all the picked things
 * together, as far as their constraints let them, one edit to undo; Escape takes the drag back; a press without a drag
 * is a click on what lies under it.
 */
internal class ChosenHandleMoves(private val session: Session, private val pointerNow: () -> SketchPointer?) : SketchHandleActions {
    // Whether a drag of the picked things is under way: the gesture's own state.
    private var held = false

    override fun onDrag(from: Offset, to: Offset) {
        val pointer = pointerNow() ?: return
        if (!held) held = pointer.grab(from, Grabbed.PICKED)
        if (held) pointer.dragTo(to)
    }

    override fun onDrop() {
        if (held) pointerNow()?.drop()
        held = false
    }

    override fun onBack() {
        if (held) {
            // All the drag moved goes back where it was, and nothing is left to undo.
            session.view.sketch.snap = null
            session.backToGestureStart()
            pointerNow()?.drop()
        }
        held = false
    }

    override fun onPress(at: Offset, modifiers: PointerKeyboardModifiers) {
        pointerNow()?.click(at, modifiers.addsToSelection)
    }
}

/**
 * The handle of what is picked in the sketch open in [session], seen through [camera], drawn and dragged on the view;
 * [pointer] is the viewport's pointer in that sketch, as it is now.
 */
@Composable
internal fun SketchChosenHandle(session: Session, camera: () -> Camera, width: Int, height: Int, pointer: () -> SketchPointer?) {
    val moves = remember(session) { ChosenHandleMoves(session, pointer) }
    val mode = session.view.sketch
    val feature = mode.feature
    val sketch = feature?.let { sketchOf(session, it)?.flat() }
    val solved = feature?.let { session.evaluation.sketches[it] }
    if (sketch == null || solved == null) return
    val screen = { point: Vec2 ->
        camera().project(lifted(solved.frame, point), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    }
    val handle = chosenHandle(mode, sketch, solved, screen) ?: return
    SketchHandle(handle, moves)
}
