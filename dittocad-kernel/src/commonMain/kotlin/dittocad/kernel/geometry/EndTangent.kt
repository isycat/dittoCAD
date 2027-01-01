package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Vec3

internal fun Curve.endTangent(t: Double): Vec3 {
    val along = derivative(t)
    if (along.length > 0.0) return along.normalized()
    if (this is BSplineCurve) {
        if (t == from && knots.first() == t) leaving(points)?.let { return it }
        if (t == to && knots.last() == t) leaving(points.asReversed())?.let { return -it }
    }
    fail(FailureKind.INVALID_INPUT, "the edge has no direction at its end", listOf(point(t)))
}

// At a clamped end the first distinct control of the end span gives the one-sided tangent.
private fun BSplineCurve.leaving(controls: List<Vec3>): Vec3? = (1..degree).firstNotNullOfOrNull { index ->
    (controls[index] - controls.first()).takeIf { it.length > 0.0 }?.normalized()
}
