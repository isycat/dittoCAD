package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch

/** The curve of [this] sketch with [id], or null. */
internal fun SketchDefinition.curveOf(id: SketchCurveId): SketchCurve? = curves.firstOrNull { it.id == id }

/**
 * Where sketch curves come nearest, as solved, read as the gap and touching constraints read them: a line along its
 * whole line, a circle or an arc round its whole circle.
 */
internal object Nearest {
    /** The point of [curve] nearest [point]: square to a line, on a round towards the point, or on a spline. */
    fun toCurve(point: Vec2, curve: SketchCurve, solved: SolvedSketch): Vec2? = when (curve) {
        is SketchCurve.Line -> ends(curve, solved)?.let { (a, b) -> foot(point, a, b) }
        is SketchCurve.Spline -> solved.geometry.splines[curve.id]?.let { spline ->
            spline.point(spline.parameter(Vec3(point.x, point.y, 0.0))).let { Vec2(it.x, it.y) }
        }
        else -> round(curve, solved)?.let { (centre, radius) ->
            (point - centre).takeIf { it.length > 0.0 }?.let { centre + it * (radius / it.length) }
        }
    }

    /**
     * From [a] to [b] where they are nearest: from the middle of a line square across to another, from a line square
     * to a round, or between two rounds along the line through their centres; for two round one centre, up and to the
     * right of it.
     */
    fun between(a: SketchCurve, b: SketchCurve, solved: SolvedSketch): Pair<Vec2, Vec2>? = when {
        a is SketchCurve.Line && b is SketchCurve.Line -> ends(b, solved)?.let { (p, q) ->
            val middle = (p + q) * HALF
            ends(a, solved)?.let { (s, e) -> foot(middle, s, e) to middle }
        }
        a is SketchCurve.Line -> lineToRound(a, b, solved)
        b is SketchCurve.Line -> lineToRound(b, a, solved)?.let { (onLine, onRound) -> onRound to onLine }
        else -> roundToRound(a, b, solved)
    }

    /** What a gap measures: from its point to its curve, or between its two curves where they are nearest. */
    fun ofGap(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch): Pair<Vec2, Vec2>? = when (constraint) {
        is SketchConstraint.PointGap -> pointToCurve(constraint, sketch, solved)
        is SketchConstraint.CurveGap -> sketch.curveOf(constraint.a)?.let { a ->
            sketch.curveOf(constraint.b)?.let { between(a, it, solved) }
        }
        else -> null
    }

    private fun pointToCurve(gap: SketchConstraint.PointGap, sketch: SketchDefinition, solved: SolvedSketch): Pair<Vec2, Vec2>? {
        val curve = sketch.curveOf(gap.curve) ?: return null
        val point = solved.geometry.points[gap.point] ?: return null
        return toCurve(point, curve, solved)?.let { point to it }
    }

    private fun lineToRound(line: SketchCurve.Line, curve: SketchCurve, solved: SolvedSketch): Pair<Vec2, Vec2>? {
        val (a, b) = ends(line, solved) ?: return null
        val (centre, radius) = round(curve, solved) ?: return null
        val onLine = foot(centre, a, b)
        val out = (onLine - centre).takeIf { it.length > 0.0 } ?: return null
        return onLine to centre + out * (radius / out.length)
    }

    private fun roundToRound(a: SketchCurve, b: SketchCurve, solved: SolvedSketch): Pair<Vec2, Vec2>? {
        val (ca, ra) = round(a, solved) ?: return null
        val (cb, rb) = round(b, solved) ?: return null
        val apart = cb - ca
        val span = apart.length
        val way = if (span > 0.0) apart * (1 / span) else DIAGONAL
        // One inside the other: both rounds out the same way from their centres, away from the outer's centre.
        return if (span < kotlin.math.abs(ra - rb)) {
            val out = if (ra >= rb) way else way * -1.0
            (ca + out * ra) to (cb + out * rb)
        } else {
            (ca + way * ra) to (cb - way * rb)
        }
    }

    private fun foot(point: Vec2, a: Vec2, b: Vec2): Vec2 {
        val way = b - a
        val length = way dot way
        return if (length == 0.0) a else a + way * (((point - a) dot way) / length)
    }

    private fun ends(line: SketchCurve.Line, solved: SolvedSketch): Pair<Vec2, Vec2>? =
        solved.geometry.points[line.start]?.let { a -> solved.geometry.points[line.end]?.let { a to it } }

    private fun round(curve: SketchCurve, solved: SolvedSketch): Pair<Vec2, Double>? =
        curve.centre?.let(solved.geometry.points::get)?.let { centre -> solved.geometry.radii[curve.id]?.let { centre to it } }

    private const val HALF = 0.5
    private val DIAGONAL = Vec2(kotlin.math.sqrt(HALF), kotlin.math.sqrt(HALF))
}
