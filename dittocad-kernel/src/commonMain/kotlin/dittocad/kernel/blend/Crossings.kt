package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.endTangent
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * Where two curves on one face cross nearest [near]: in closed form for two lines, else by Gauss–Newton on both
 * parameters from their points nearest [near].
 */
internal fun crossingNear(first: Curve, second: Curve, near: Vec3, tolerance: Tolerance): Vec3 {
    if (first is Line && second is Line) return meet(first, second, tolerance)
    var t = first.parameter(near)
    var u = second.parameter(near)
    var step = 0
    var advancing = true
    while (advancing && step < CROSSING_STEPS) {
        val miss = first.point(t) - second.point(u)
        val da = first.derivative(t)
        val db = second.derivative(u) * -1.0
        val p = da dot da
        val q = da dot db
        val r = db dot db
        val determinant = p * r - q * q
        if (determinant <= 0.0) {
            advancing = false
        } else {
            val e = miss dot da
            val f = miss dot db
            val nextT = t - (r * e - q * f) / determinant
            val nextU = u - (p * f - q * e) / determinant
            advancing = nextT != t || nextU != u
            t = nextT
            u = nextU
        }
        step++
    }
    val point = first.point(t)
    if (point.distanceTo(second.point(u)) > tolerance.linear) {
        fail(FailureKind.INVALID_INPUT, "a blend's contact misses an edge at its corner", listOf(near))
    }
    return point
}

private const val CROSSING_STEPS = 40

/**
 * How far past the ends of [edge] a fillet of [radius] between the two [faces] may meet the fillet of the edge beside
 * it: where a face turns back round its corner, as at the bottom of a V groove's end, the two contacts lie on either side
 * of the corner and cross beyond it, the further on the narrower the V, though no further than the face reaches.
 */
internal fun pastSharpCorners(edge: Edge, faces: Pair<Face, Face>, radius: Double, tolerance: Tolerance): Double =
    faces.toList().maxOf { face ->
        val other = if (face === faces.first) faces.second else faces.first
        val corners = face.loops.flatMap { loop -> loop.coedges.zip(loop.coedges.drop(1) + loop.coedges.first()) }
            .filter { (into, out) -> (into.edge === edge) != (out.edge === edge) }
        corners.maxOfOrNull { (into, out) ->
            val (at, normal) = into.endVertex.position.let { it to face.normalAt(it) }
            val back = into.edge.curve.endTangent(into.endParameter) * if (into.forward) -1.0 else 1.0
            val ahead = out.edge.curve.endTangent(out.startParameter) * if (out.forward) 1.0 else -1.0
            val turnsBack = ((ahead cross back) dot normal) < -tolerance.angular
            val setback = radius * halfTangent(normal, other.normalAt(at))
            if (turnsBack) minOf(setback / halfTangent(back, ahead), face.bounds.size.length) else 0.0
        } ?: 0.0
    }

/** The tangent of half the angle between the unit vectors [a] and [b]. */
private fun halfTangent(a: Vec3, b: Vec3): Double = (a cross b).length / (1.0 + (a dot b))

/**
 * The branch of the curve where two surfaces cross that runs from [from] to [to], both on both, found in a box about the
 * two no wider than their distance apart each way: the surfaces may touch or cross again further off, as two chamfers'
 * do beyond their corner.
 */
internal fun between(first: Surface, second: Surface, from: Vec3, to: Vec3, tolerance: Tolerance): Curve {
    val margin = Vec3(1.0, 1.0, 1.0) * (from.distanceTo(to) * BETWEEN_MARGIN)
    val region = Aabb(
        Vec3(minOf(from.x, to.x), minOf(from.y, to.y), minOf(from.z, to.z)) - margin,
        Vec3(maxOf(from.x, to.x), maxOf(from.y, to.y), maxOf(from.z, to.z)) + margin,
    )
    val curves = (intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves)?.curves
    var best: Curve? = null
    var bestOff = Double.POSITIVE_INFINITY
    if (curves != null) {
        for (curve in curves) {
            val off = maxOf(
                curve.point(curve.parameter(from)).distanceTo(from),
                curve.point(curve.parameter(to)).distanceTo(to),
            )
            if (off < bestOff) {
                bestOff = off
                best = curve
            }
        }
    }
    return best?.takeIf { bestOff <= tolerance.linear }
        ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "two blends at a corner do not meet along one curve between their ends", listOf(from, to))
}

private const val BETWEEN_MARGIN = 0.5

/** The stretch of [curve] a crossing about [near] is looked for in ([crossings]). */
internal fun crossingSpan(curve: Curve, near: Vec3, size: Double): Pair<Double, Double> {
    val around = curve.parameter(near)
    val reach = around - size * CROSSING_REACH to around + size * CROSSING_REACH
    // A contact round a spiral or a traced path of centres runs only as far as the path does: so does one along a branch
    // through a touching point, which cut short of coming back to that point has nothing past its cut.
    val spine = (curve as? ContactCurve)?.spine
    val span = (spine as? ConicalSpiral)?.span ?: (spine as? IntersectionCurve)?.let { 0.0..it.trace.lengths.last() }
        ?: (spine as? TouchingBranch)?.let { 0.0..it.span }
        // A chamfer's cut runs by its edge's own parameter, and no further past its ends than its face is carried.
        ?: (curve as? NormalFoot)?.takeIf { it.edge !is Line }?.open
    return curve.period?.let { around - it / 2 to around + it / 2 }
        ?: span?.let { maxOf(it.start, reach.first) to minOf(it.endInclusive, reach.second) }
        ?: reach
}

/** How many of a blend's sizes either way of a point its contact is searched for a crossing. */
private const val CROSSING_REACH = 1000.0
