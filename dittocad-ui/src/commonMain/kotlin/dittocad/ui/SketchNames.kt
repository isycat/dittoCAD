package dittocad.ui

import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.numbers.coordinates

/**
 * What [sketch]'s points, curves and constraints are called where they are listed: by what they are and what they
 * hold, as [solved] has them, never by their ids. A line by its length, a circle or an arc by its radius, a point by
 * where it is; a constraint by what it holds of those. Unsolved, by what they are alone.
 */
class SketchNames(private val sketch: SketchDefinition, private val solved: SolvedSketch?) {
    /** A curve, as "Line 37.821 mm", "Circle R 5 mm" or "Arc R 4 mm". */
    fun curve(id: SketchCurveId): String {
        val curve = sketch.curvesById[id] ?: return "A curve no longer there"
        // A line's length in space: a free one's ends are off the plane at their heights.
        val at = { point: SketchPointId -> solved?.geometry?.at(point) }
        val named = when (curve) {
            is SketchCurve.Line ->
                "Line" + at(curve.start)?.let { a -> at(curve.end)?.let { b -> " ${length(a.distanceTo(b))}" } }.orEmpty()
            is SketchCurve.Circle -> "Circle" + radius(id)
            is SketchCurve.Arc -> "Arc" + radius(id)
            is EquationCurve -> equationName(curve)
            is SketchCurve.Spline -> "Spline"
        }
        // A construction curve is named as one: "Construction line 30 mm".
        return if (curve.construction) "Construction " + named.replaceFirstChar(Char::lowercase) else named
    }

    /** A point, as "Origin" or "Point at 10, 5 mm". */
    fun point(id: SketchPointId): String = when {
        id == SketchPointId.ORIGIN -> "Origin"
        else -> "Point" + solved?.geometry?.points?.get(id)?.let { " at ${Units.shown.coordinates(it.x, it.y)}" }.orEmpty()
    }

    /** A constraint, by what it holds: "Line 37.821 mm level", "Length 30 mm of line 30 mm", "Radius 5 mm of circle R 5 mm". */
    fun constraint(constraint: SketchConstraint): String = when (constraint) {
        is SketchConstraint.Coincident -> "${point(constraint.a)} on ${lower(point(constraint.b))}"
        is SketchConstraint.Horizontal -> "${curve(constraint.line)} level"
        is SketchConstraint.Vertical -> "${curve(constraint.line)} upright"
        is SketchConstraint.Parallel -> "${curve(constraint.a)} parallel to ${lower(curve(constraint.b))}"
        is SketchConstraint.Collinear -> "${curve(constraint.a)} in line with ${lower(curve(constraint.b))}"
        is SketchConstraint.Symmetric ->
            "${point(constraint.a)} mirrored to ${lower(point(constraint.b))} across ${lower(curve(constraint.line))}"
        is SketchConstraint.Perpendicular -> "${curve(constraint.a)} perpendicular to ${lower(curve(constraint.b))}"
        is SketchConstraint.Equal -> "${curve(constraint.a)} equal to ${lower(curve(constraint.b))}"
        is SketchConstraint.OnCurve -> "${point(constraint.point)} on ${lower(curve(constraint.curve))}"
        is SketchConstraint.Midpoint -> "${point(constraint.point)} halfway along ${lower(curve(constraint.line))}"
        is SketchConstraint.Tangent -> "${curve(constraint.line)} touching ${lower(curve(constraint.curve))}" +
            constraint.at?.let { " at ${lower(point(it))}" }.orEmpty()
        is SketchConstraint.RoundsTouching -> "${curve(constraint.a)} touching ${lower(curve(constraint.b))}"
        is SketchConstraint.Concentric -> "${curve(constraint.a)} round the centre of ${lower(curve(constraint.b))}"
        is SketchConstraint.PointGap -> "${constraint.value} from ${lower(point(constraint.point))} to ${lower(curve(constraint.curve))}"
        is SketchConstraint.CurveGap -> "${constraint.value} between ${lower(curve(constraint.a))} and ${lower(curve(constraint.b))}"
        is SketchConstraint.Fixed -> "${point(constraint.point)} fixed"
        is SketchConstraint.Distance -> lineBetween(constraint.a, constraint.b)?.let { "Length ${constraint.value} of ${lower(curve(it))}" }
            ?: "${constraint.value} from ${lower(point(constraint.a))} to ${lower(point(constraint.b))}"
        is SketchConstraint.HorizontalDistance ->
            "${constraint.value} across from ${lower(point(constraint.a))} to ${lower(point(constraint.b))}"
        is SketchConstraint.VerticalDistance -> "${constraint.value} up from ${lower(point(constraint.a))} to ${lower(point(constraint.b))}"
        is SketchConstraint.Radius -> "Radius ${constraint.value} of ${lower(curve(constraint.curve))}"
        is SketchConstraint.Offset -> "${curve(constraint.curve)} ${constraint.value} off ${lower(curve(constraint.from))}"
        is SketchConstraint.Angle -> "Angle ${constraint.value} from ${lower(curve(constraint.a))} to ${lower(curve(constraint.b))}"
        is SketchConstraint.UsesEdge -> "${curve(constraint.curve)} on the model's edge"
        is SketchConstraint.LinearPattern ->
            "Pattern of ${constraint.copies.size + 1}, ${constraint.value} apart" +
                constraint.along?.let { " along ${lower(curve(it))}" }.orEmpty()
        is SketchConstraint.CircularPattern ->
            "Pattern of ${constraint.copies.size + 1}, ${constraint.value} apart round ${lower(point(constraint.centre))}"
    }

    private fun radius(id: SketchCurveId): String = solved?.geometry?.radii?.get(id)?.let { " R ${length(it)}" }.orEmpty()

    private fun lineBetween(a: SketchPointId, b: SketchPointId): SketchCurveId? =
        sketch.curves.filterIsInstance<SketchCurve.Line>().firstOrNull { setOf(it.start, it.end) == setOf(a, b) }?.id

    private fun length(millimetres: Double): String = Units.shown.length(millimetres)

    // A name inside another reads in lower case, but for what is never lowered: "Origin" stays a name of its own.
    private fun lower(name: String): String = if (name == "Origin") "the origin" else name.replaceFirstChar(Char::lowercase)
}
