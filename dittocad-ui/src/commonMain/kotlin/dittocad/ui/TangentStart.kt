package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Where a tangent arc starts: at [point], standing [at], the end of [curve], a line or an arc, leaving it along [way]. */
class TangentStart(val point: SketchPointId, val at: Vec2, val way: Vec2, val curve: SketchCurve)

/**
 * Where a tangent arc from [point] starts, as [solved] has the sketch: the end of the one line or arc that ends there,
 * run on the way it was going; null where no line or arc ends there, or two do.
 */
fun tangentStart(sketch: SketchDefinition, solved: SolvedSketch, point: SketchPointId): TangentStart? {
    val points = solved.geometry.points
    val curve = sketch.curves.filter { (it is SketchCurve.Line || it is SketchCurve.Arc) && point in it.ends }.singleOrNull()
    val at = points[point]
    val way = when {
        at == null -> null
        curve is SketchCurve.Line -> at - points.getValue(if (curve.start == point) curve.end else curve.start)
        curve is SketchCurve.Arc -> (at - points.getValue(curve.centre)).let { Vec2(-it.y, it.x) * if (curve.end == point) 1.0 else -1.0 }
        else -> null
    }
    return way?.takeIf { it.length > 0.0 }?.let { TangentStart(point, checkNotNull(at), it * (1 / it.length), checkNotNull(curve)) }
}

/** The circle of a tangent arc from [start] to [end]: its centre and radius, and whether it turns left; null where [end] lies straight on. */
private class TangentCircle(val centre: Vec2, val radius: Double, val left: Boolean)

private fun circleOf(start: TangentStart, end: Vec2): TangentCircle? {
    val chord = end - start.at
    val normal = Vec2(-start.way.y, start.way.x)
    val across = chord dot normal
    if (abs(across) <= IN_LINE * chord.length) return null
    // The centre lies on the normal at the start, as far from the end as from the start.
    val signed = (chord dot chord) / (2 * across)
    return TangentCircle(start.at + normal * signed, abs(signed), across > 0)
}

/** The points of the tangent arc from [start] to [end], to draw it before it is placed; empty where [end] lies straight on. */
fun tangentArcPoints(start: TangentStart, end: Vec2, steps: Int): List<Vec2> {
    val circle = circleOf(start, end) ?: return emptyList()
    val from = atan2(start.at.y - circle.centre.y, start.at.x - circle.centre.x)
    val to = atan2(end.y - circle.centre.y, end.x - circle.centre.x)
    val sweep = if (circle.left) (to - from).mod(2 * PI) else -(from - to).mod(2 * PI)
    return (0..steps).map { from + sweep * it / steps }.map { circle.centre + Vec2(cos(it), sin(it)) * circle.radius }
}

/**
 * [this] sketch with an arc from [start] to [end] that leaves the curve it starts from smoothly, held touching it there:
 * a line by Tangent at its end, an arc by Touching; and the point the arc ends at, to go on from. Null where [end]
 * lies straight on from the start, which no arc reaches.
 */
fun SketchDefinition.withTangentArc(start: TangentStart, end: Placed): Pair<SketchDefinition, SketchPointId>? {
    val circle = circleOf(start, end.at) ?: return null
    val (withCentre, centre) = addingPoint(circle.centre.x, circle.centre.y)
    val (withEnd, last) = withCentre.pointAt(end)
    // Arcs run counterclockwise: from the start where it turns left, else from the end.
    val (from, to) = if (circle.left) start.point to last else last to start.point
    val (withArc, arc) = withEnd.addingCurve { SketchCurve.Arc(it, centre, from, to, circle.radius) }
    val touching = when (start.curve) {
        is SketchCurve.Line -> SketchConstraint.Tangent(start.curve.id, arc, start.point)
        else -> SketchConstraint.RoundsTouching(start.curve.id, arc)
    }
    return withArc.constrained(touching) to last
}

/** Why a tangent arc did not start at [at], and what to do instead. */
fun noTangentStart(at: Vec3) = Problem(
    "A tangent arc starts at the end of one line or arc",
    at = listOf(at),
    remedy = "Click the free end of a line or an arc",
)

/** Why a tangent arc was not drawn to [at], its end lying straight on from its start, and what to do instead. */
fun tangentArcInLine(at: Vec3) = Problem(
    "No arc reaches there: it lies straight on from where the arc starts",
    at = listOf(at),
    remedy = "Click to one side, or draw a line",
)

// An end this little off the start's way, as a share of how far it is, lies straight on from it: the arc would be
// over 5000 times as wide as it is long, which is a line drawn a pixel off, not an arc.
private const val IN_LINE = 1e-4
