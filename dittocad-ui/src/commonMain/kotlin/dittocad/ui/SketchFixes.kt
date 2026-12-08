package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * How a free point can go, in words, from the ways [ways] the solver found: anywhere, along one axis, or along a line
 * at an angle.
 */
fun motionText(ways: List<Vec2>): String {
    val way = ways.singleOrNull() ?: return Language.spoken.movesAnywhere()
    val degrees = (atan2(way.y, way.x) * HALF_TURN_DEGREES / PI).let { if (it < 0) it + HALF_TURN_DEGREES else it }
        .let { if (it >= HALF_TURN_DEGREES - HALF_DEGREE) 0.0 else it }
    return when {
        abs(degrees) < HALF_DEGREE -> Language.spoken.slidesLeftAndRight()
        abs(degrees - RIGHT_ANGLE_DEGREES) < HALF_DEGREE -> Language.spoken.slidesUpAndDown()
        else -> Language.spoken.slidesAlongALineAt(degrees.roundToInt())
    }
}

/**
 * [sketch] with the free point [point] dimensioned where it is now, from the origin, along each axis it can go:
 * a horizontal distance where it can go across, a vertical one where it can go up and down. The sizes are as the
 * Distance tool would write them, to edit afterwards.
 */
fun dimensionedPoint(sketch: SketchDefinition, solved: SolvedSketch, point: SketchPointId): SketchDefinition {
    val ways = solved.freedom.motions[point].orEmpty()
    val at = solved.geometry.points[point] ?: return sketch
    if (ways.isEmpty()) return sketch
    val across = ways.size > 1 || abs(ways.single().x) >= abs(ways.single().y)
    val upAndDown = ways.size > 1 || !across
    var dimensioned = sketch
    // Each from the origin to the point, or back, so the size is never below nothing.
    if (across) {
        val (a, b) = if (at.x >= 0) SketchPointId.ORIGIN to point else point to SketchPointId.ORIGIN
        dimensioned = dimensioned.constrained(SketchConstraint.HorizontalDistance(a, b, startingSize(abs(at.x))))
    }
    if (upAndDown) {
        val (a, b) = if (at.y >= 0) SketchPointId.ORIGIN to point else point to SketchPointId.ORIGIN
        dimensioned = dimensioned.constrained(SketchConstraint.VerticalDistance(a, b, startingSize(abs(at.y))))
    }
    return dimensioned
}

/** [sketch] with the circle or arc [curve], whose radius is free, given its radius as it is now. */
fun dimensionedRadius(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId): SketchDefinition =
    solved.geometry.radii[curve]?.let { sketch.constrained(SketchConstraint.Radius(curve, startingSize(it))) } ?: sketch

/** What one step towards fully defining [sketch] adds: the first free point dimensioned, else the first free radius. */
fun definingStep(sketch: SketchDefinition, solved: SolvedSketch): SketchDefinition? {
    val point = sketch.points.map { it.id }.firstOrNull { it in solved.freedom.motions }
    if (point != null) return dimensionedPoint(sketch, solved, point)
    val curve = sketch.curves.map { it.id }.firstOrNull { it in solved.freedom.curves } ?: return null
    return dimensionedRadius(sketch, solved, curve)
}

/**
 * Fully defines the open sketch [feature] as it stands, one edit to undo: a step at a time, each free point
 * dimensioned from the origin and each free radius given its size, until nothing can move, or a step frees nothing
 * more. Returns how many ways it could move that it took away.
 */
fun Session.fullyDefine(feature: FeatureId): Int {
    val before = evaluation.sketches[feature]?.freedom?.count ?: return 0
    beginGesture()
    var left = before
    var steps = 0
    while (left > 0 && steps++ <= before && definedFurther(feature, left)) {
        left = evaluation.sketches[feature]?.freedom?.count ?: 0
    }
    endGesture()
    return before - left
}

/**
 * Takes one step towards fully defining [feature], which can move [left] ways: whether it took one away. A step that
 * takes none away, or over-constrains the sketch, is taken back.
 */
private fun Session.definedFurther(feature: FeatureId, left: Int): Boolean {
    val solved = evaluation.sketches[feature]?.takeIf { it.conflicting.isEmpty() } ?: return false
    var was: SketchDefinition? = null
    var stepped = false
    editSketch(feature) { sketch ->
        was = sketch
        definingStep(sketch, solved)?.also { stepped = true } ?: sketch
    }
    if (!stepped) return false
    val now = evaluation.sketches[feature]
    if (now == null || now.conflicting.isNotEmpty() || now.freedom.count >= left) {
        was?.let { editSketch(feature) { _ -> it } }
        return false
    }
    return true
}

/**
 * [feature] without its constraint [index], its points left where they were drawn: where constraints cannot all hold,
 * where the solver left them answers nothing, and may have drawn a line down to nothing.
 */
fun Session.withoutConstraint(feature: FeatureId, index: Int) = update(feature) { current ->
    val sketch = (current.definition as SketchFeature).sketch
    current.copy(definition = SketchFeature(sketch.copy(constraints = sketch.constraints.filterIndexed { at, _ -> at != index })))
}

private const val HALF_TURN_DEGREES = 180.0
private const val RIGHT_ANGLE_DEGREES = 90.0
private const val HALF_DEGREE = 0.5
