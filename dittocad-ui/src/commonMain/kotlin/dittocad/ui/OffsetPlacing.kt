package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted

/**
 * An offset being placed, as a drawing tool places a curve: made where the curve [from] was clicked, at [pixel], it
 * follows the pointer, its distance how far the pointer is from [from] and its side the pointer's, until a click, Enter
 * on a distance typed places it; Escape or a right click takes it back. The whole of it is one step of undo.
 */
class OffsetPlacing(val from: SketchCurveId, val pixel: Offset, internal val finish: () -> Unit) {
    /** Whether the pointer has left the click, beyond a click's reach: from then on the copy follows it wherever it goes. */
    var following = false
        private set

    /** Whether the copy follows the pointer at [at], [reach] being how far from the click it must go first. */
    fun follows(at: Offset, reach: Float): Boolean {
        following = following || (at - pixel).getDistance() > reach
        return following
    }
}

/** The last offset of [from] in [this] sketch, by its place, or null. */
internal fun SketchDefinition.offsetOf(from: SketchCurveId): Int? =
    constraints.indexOfLast { it is SketchConstraint.Offset && it.from == from }.takeIf { it >= 0 }

/**
 * Starts placing an offset in sketch [feature], [make] drawing it, clicked on its curve [from] at [pixel]: the tool
 * ending while it is placed places it where it stands.
 */
fun Session.startOffset(feature: FeatureId, from: SketchCurveId, pixel: Offset, make: (SketchDefinition) -> SketchDefinition) {
    beginGesture()
    editSketch(feature, make)
    if (sketchOf(this, feature)?.offsetOf(from) == null) {
        endGesture()
        return
    }
    view.sketch.offsetting = OffsetPlacing(from, pixel) { endGesture() }
}

/** The offset being placed brought to [pointer], a point of the sketch's plane: that far from its curve, on its side. */
fun Session.offsetTo(feature: FeatureId, pointer: Vec2) {
    val from = view.sketch.offsetting?.from ?: return
    val sketch = sketchOf(this, feature) ?: return
    val solved = evaluation.sketches[feature] ?: return
    val index = sketch.offsetOf(from) ?: return
    val source = sketch.curveOf(from) ?: return
    val copy = sketch.curveOf((sketch.constraints[index] as SketchConstraint.Offset).curve) ?: return
    val distance = Nearest.toCurve(pointer, source, solved)?.distanceTo(pointer)?.takeIf { it > SMALLEST } ?: return
    val flip = sideOf(source, copy, solved) != pointerSide(source, pointer, solved)
    val placed = sketch.offsetAgain(solved, index, flip, OffsetDistance(distance, startingSize(distance)))
        ?: return refuse(offsetRefused(listOf(lifted(solved.frame, pointer))))
    // Placed again, what it said while it could not be is said no more.
    if (view.refused?.message?.startsWith(OFFSET_REFUSED) == true) view.refused = null
    editSketch(feature) { placed }
}

/** Places the offset being placed, at the distance [written] where one was typed, else where it stands. */
fun Session.placeOffset(feature: FeatureId, written: String? = null) {
    val from = view.sketch.offsetting?.from ?: return
    written?.let { size -> editSketch(feature) { sketch -> sketch.offsetOf(from)?.let { sketch.resizedAt(it, size) } ?: sketch } }
    view.sketch.offsetting = null
    view.sketch.typed = null
    endGesture()
    view.sketch.drawn()
}

/** Takes back the offset being placed. */
fun Session.cancelOffset() {
    view.sketch.offsetting ?: return
    backToGestureStart()
    view.sketch.offsetting = null
    view.sketch.typed = null
    endGesture()
}

/** Which side of [source] its copy [copy] stands: left of a line, or outside a round. */
private fun sideOf(source: SketchCurve, copy: SketchCurve, solved: SolvedSketch): Boolean = when (source) {
    is SketchCurve.Line, is SketchCurve.Spline -> solved.geometry.points[copy.points.first()]?.let { pointerSide(source, it, solved) }
        ?: true
    else -> (solved.geometry.radii[copy.id] ?: 0.0) > (solved.geometry.radii[source.id] ?: 0.0)
}

/** Which side of [source] [at] lies: left of a line or a spline, or outside a round. */
private fun pointerSide(source: SketchCurve, at: Vec2, solved: SolvedSketch): Boolean {
    val points = solved.geometry.points
    return when (source) {
        is SketchCurve.Line -> points[source.start]?.let { a -> points[source.end]?.let { Predicates.orient2d(a, it, at) >= 0 } } ?: true
        is SketchCurve.Spline -> solved.geometry.splines[source.id]?.let { spline ->
            val t = spline.parameter(Vec3(at.x, at.y, 0.0))
            val (on, runs) = spline.point(t) to spline.derivative(t)
            (runs.x * (at.y - on.y) - runs.y * (at.x - on.x)) >= 0.0
        } ?: true
        else -> source.centre?.let(points::get)?.let { centre ->
            at.distanceTo(centre) > (solved.geometry.radii[source.id] ?: 0.0)
        } ?: true
    }
}

// An offset narrower than this, a pointer on the curve itself, is not followed.
private const val SMALLEST = 1e-3

/** Cancels the sketch tool in use, as a right click does: an offset being placed is taken back; true where a tool was in use. */
fun Session.cancelOffsetAndStop(): Boolean {
    cancelOffset()
    return view.sketch.stopTool()
}
