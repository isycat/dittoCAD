package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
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
