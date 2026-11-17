package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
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
