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
        val curve = sketch.curvesById[id] ?: return Language.spoken.aCurveNoLongerThere()
        // A line's length in space: a free one's ends are off the plane at their heights.
        val at = { point: SketchPointId -> solved?.geometry?.at(point) }
        val named = when (curve) {
            is SketchCurve.Line ->
                "Line" + at(curve.start)?.let { a -> at(curve.end)?.let { b -> " ${length(a.distanceTo(b))}" } }.orEmpty()
            is SketchCurve.Circle -> "Circle" + radius(id)
            is SketchCurve.Arc -> "Arc" + radius(id)
            is EquationCurve -> equationName(curve)
            is SketchCurve.Spline -> Language.spoken.spline()
        }
        // A construction curve is named as one: "Construction line 30 mm".
        return if (curve.construction) "Construction " + named.replaceFirstChar(Char::lowercase) else named
    }

    /** A point, as "Origin" or "Point at 10, 5 mm". */
    fun point(id: SketchPointId): String = when {
        id == SketchPointId.ORIGIN -> Language.spoken.origin()
        else -> "Point" + solved?.geometry?.points?.get(id)?.let { " at ${Units.shown.coordinates(it.x, it.y)}" }.orEmpty()
    }

    /** A constraint, by what it holds: "Line 37.821 mm level", "Length 30 mm of line 30 mm", "Radius 5 mm of circle R 5 mm". */
    fun constraint(constraint: SketchConstraint): String = when (constraint) {
        is SketchConstraint.Coincident -> "${point(constraint.a)} on ${lower(point(constraint.b))}"
        is SketchConstraint.Horizontal -> "${curve(constraint.line)} level"
        is SketchConstraint.Vertical -> "${curve(constraint.line)} upright"
        is SketchConstraint.Parallel -> Language.spoken.parallelTo2(curve(constraint.a), lower(curve(constraint.b)))
        is SketchConstraint.Collinear -> Language.spoken.inLineWith(curve(constraint.a), lower(curve(constraint.b)))
        is SketchConstraint.Symmetric ->
            Language.spoken.mirroredToAcross(point(constraint.a), lower(point(constraint.b)), lower(curve(constraint.line)))
        is SketchConstraint.Perpendicular -> Language.spoken.perpendicularTo(curve(constraint.a), lower(curve(constraint.b)))
        is SketchConstraint.Equal -> Language.spoken.equalTo(curve(constraint.a), lower(curve(constraint.b)))
        is SketchConstraint.OnCurve -> "${point(constraint.point)} on ${lower(curve(constraint.curve))}"
        is SketchConstraint.Midpoint -> Language.spoken.halfwayAlong(point(constraint.point), lower(curve(constraint.line)))
        is SketchConstraint.Tangent -> "${curve(constraint.line)} touching ${lower(curve(constraint.curve))}" +
            constraint.at?.let { " at ${lower(point(it))}" }.orEmpty()
        is SketchConstraint.RoundsTouching -> "${curve(constraint.a)} touching ${lower(curve(constraint.b))}"
        is SketchConstraint.Concentric -> Language.spoken.roundTheCentreOf(curve(constraint.a), lower(curve(constraint.b)))
        is SketchConstraint.PointGap -> Language.spoken.fromTo(
            constraint.value,
            lower(point(constraint.point)),
            lower(curve(constraint.curve)),
        )
        is SketchConstraint.CurveGap -> Language.spoken.betweenAnd(constraint.value, lower(curve(constraint.a)), lower(curve(constraint.b)))
        is SketchConstraint.Fixed -> "${point(constraint.point)} fixed"
        is SketchConstraint.Distance -> lineBetween(constraint.a, constraint.b)?.let {
            Language.spoken.lengthOf(constraint.value, lower(curve(it)))
        }
            ?: Language.spoken.fromTo2(constraint.value, lower(point(constraint.a)), lower(point(constraint.b)))
        is SketchConstraint.HorizontalDistance ->
            Language.spoken.acrossFromTo(constraint.value, lower(point(constraint.a)), lower(point(constraint.b)))
        is SketchConstraint.VerticalDistance -> Language.spoken.upFromTo(
            constraint.value,
            lower(point(constraint.a)),
            lower(point(constraint.b)),
        )
        is SketchConstraint.Radius -> Language.spoken.radiusOf(constraint.value, lower(curve(constraint.curve)))
        is SketchConstraint.Offset -> "${curve(constraint.curve)} ${constraint.value} off ${lower(curve(constraint.from))}"
        is SketchConstraint.Angle -> Language.spoken.angleFromTo(constraint.value, lower(curve(constraint.a)), lower(curve(constraint.b)))
        is SketchConstraint.UsesEdge -> Language.spoken.onTheModelSEdge(curve(constraint.curve))
        is SketchConstraint.LinearPattern ->
            "Pattern of ${constraint.copies.size + 1}, ${constraint.value} apart" +
                constraint.along?.let { " along ${lower(curve(it))}" }.orEmpty()
        is SketchConstraint.CircularPattern ->
            Language.spoken.patternOfApartRound(constraint.copies.size + 1, constraint.value, lower(point(constraint.centre)))
    }

    /** What a constraint is of, without what it holds of that: the curves and points it names. */
    fun subject(constraint: SketchConstraint): String = itemsOf(constraint).mapNotNull {
        when (it) {
            is SketchItem.Point -> point(it.id)
            is SketchItem.Curve -> curve(it.id)
            is SketchItem.Constraint, is SketchItem.Region, is SketchItem.Text -> null
        }
    }.joinToString()

    private fun radius(id: SketchCurveId): String = solved?.geometry?.radii?.get(id)?.let { " R ${length(it)}" }.orEmpty()

    private fun lineBetween(a: SketchPointId, b: SketchPointId): SketchCurveId? =
        sketch.curves.filterIsInstance<SketchCurve.Line>().firstOrNull { setOf(it.start, it.end) == setOf(a, b) }?.id

    private fun length(millimetres: Double): String = Units.shown.length(millimetres)

    // A name inside another reads in lower case, but for what is never lowered: "Origin" stays a name of its own.
    private fun lower(name: String): String = if (name == "Origin") Language.spoken.theOrigin() else name.replaceFirstChar(Char::lowercase)
}
