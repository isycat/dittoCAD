package dittocad.kernel.construct

import dittocad.kernel.geometry.ARC_PER_CHORD
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.locate
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge

internal class WallContact(val point: Vec3, val first: Double, val second: Double) {
    fun onSeam(a: Edge, b: Edge, line: Line, patch: Surface, fit: Tolerance): WallContact? {
        if (line.point(line.parameter(point)).distanceTo(point) <= fit.linear) return null
        val middle = line.parameter(a.bounds.center)
        val reach = a.bounds.size.length / 2 + fit.linear
        val roots = curveSurfaceContact(line, middle - reach, middle + reach, patch, fit)
        return roots.parameters.mapNotNull { at ->
            val p = line.point(at)
            if (b.bounds.contains(p, fit.linear)) atContact(a, b, p, fit) else null
        }.singleOrNull()
    }

    private fun atContact(a: Edge, b: Edge, p: Vec3, fit: Tolerance): WallContact? {
        val x = a.onPiece(first, p) ?: return null
        val y = b.onPiece(second, p) ?: return null
        val endA = a.curve.point(x)
        val endB = b.curve.point(y)
        val miss = maxOf(p.distanceTo(endA), p.distanceTo(endB))
        val separation = maxOf(point.distanceTo(b.curve.point(second)), endA.distanceTo(endB))
        val bound = separation + a.deviation(first, x, fit) + b.deviation(second, y, fit)
        val turn = a.curve.derivative(x).normalized() cross b.curve.derivative(y).normalized()
        return WallContact(p, x, y).takeIf { miss <= fit.linear && bound <= fit.linear && turn.length <= fit.angular }
    }

    private fun Edge.onPiece(from: Double, p: Vec3): Double? {
        val path = curve as? IntersectionCurve ?: return null
        val (wrapped, piece) = path.trace.locate(from)
        if (wrapped !in piece.from..piece.to) return null
        val travel = (parameterOf(p) - from).coerceIn(piece.from - wrapped, piece.to - wrapped)
        return (from + travel).coerceIn(start, end)
    }

    // At matching arc fractions the chord error is bounded by curvature times squared arc length over eight.
    private fun Edge.deviation(from: Double, to: Double, fit: Tolerance): Double {
        val path = curve as IntersectionCurve
        val piece = path.trace.locate(from).second
        val p = path.point(from)
        val q = path.point(to)
        val ends = listOf(startVertex.position, endVertex.position)
        val nearEnd = ends.any { minOf(it.distanceTo(p), it.distanceTo(q)) <= fit.linear }
        if (nearEnd) return Double.POSITIVE_INFINITY
        val half = p.distanceTo(q) * ARC_PER_CHORD / 2
        return piece.curvature * half * half / 2
    }
}
