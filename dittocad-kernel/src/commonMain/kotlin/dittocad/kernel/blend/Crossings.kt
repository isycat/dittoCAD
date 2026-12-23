package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3

/**
 * Where two curves on one face cross nearest [near]: in closed form for two lines, else by Gauss–Newton on both
 * parameters from their points nearest [near].
 */
internal fun crossingNear(first: Curve, second: Curve, near: Vec3, tolerance: Tolerance): Vec3 {
    if (first is Line && second is Line) return meet(first, second, tolerance)
    val start = first.parameter(near) to second.parameter(near)
    val (t, u) = (0 until CROSSING_STEPS).fold(start) { (t, u), _ ->
        val miss = first.point(t) - second.point(u)
        val (da, db) = first.derivative(t) to second.derivative(u) * -1.0
        val (p, q, r) = Triple(da dot da, da dot db, db dot db)
        val determinant = p * r - q * q
        if (determinant <= 0.0) return@fold t to u
        val (e, f) = (miss dot da) to (miss dot db)
        (t - (r * e - q * f) / determinant) to (u - (p * f - q * e) / determinant)
    }
    val point = first.point(t)
    if (point.distanceTo(second.point(u)) > tolerance.linear) {
        fail(FailureKind.INVALID_INPUT, "a blend's contact misses an edge at its corner", listOf(near))
    }
    return point
}

private const val CROSSING_STEPS = 40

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
    val off = { curve: Curve -> listOf(from, to).maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
    return (intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves)?.curves?.minByOrNull(off)
        ?.takeIf { off(it) <= tolerance.linear }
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
    return curve.period?.let { around - it / 2 to around + it / 2 }
        ?: span?.let { maxOf(it.start, reach.first) to minOf(it.endInclusive, reach.second) }
        ?: reach
}

/** How many of a blend's sizes either way of a point its contact is searched for a crossing. */
private const val CROSSING_REACH = 1000.0
