package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceNumbers
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.edgesMeeting

internal class CopiedRims(private val original: Body, private val shift: Vec3, private val fit: Tolerance) {
    fun matches(rim: Loop): Boolean = rim.coedges.all { use ->
        val edge = use.edge
        val p = edge.startVertex.position + shift
        original.edgesMeeting(Aabb(p, p), fit.linear).any { other -> matches(edge, other, p) }
    }

    private fun matches(edge: Edge, other: Edge, start: Vec3): Boolean {
        val same = start.distanceTo(other.startVertex.position) <= fit.linear
        val a = if (same) other.startVertex else other.endVertex
        val b = if (same) other.endVertex else other.startVertex
        val ends = start.distanceTo(a.position) <= fit.linear && (edge.endVertex.position + shift).distanceTo(b.position) <= fit.linear
        return ends && when (val curve = edge.curve) {
            is Line -> other.curve is Line
            is BSplineCurve -> sameSpline(curve.between(edge.start, edge.end), other, same)
            else -> false
        }
    }

    private fun sameSpline(curve: BSplineCurve, other: Edge, same: Boolean): Boolean {
        val source = other.curve as? BSplineCurve ?: return false
        val span = source.between(other.start, other.end)
        val rail = if (same) span else span.reversed()
        return curve.weights == null && rail.weights == null && follows(curve, rail)
    }

    // Elevating each pair of spans to the same degree bounds their difference by the control point gaps.
    private fun follows(first: BSplineCurve, second: BSplineCurve): Boolean {
        val degree = maxOf(first.degree, second.degree)
        val a = split(first)
        val b = split(second)
        if (a == null && b == null) {
            val left = patch(first, degree)
            val right = patch(second, degree)
            return left.indices.all { (left[it] + shift).distanceTo(right[it]) <= fit.linear }
        }
        val s = a ?: otherKnot(second, requireNotNull(b), first)
        val t = b ?: otherKnot(first, s, second)
        val interior = s > first.from && s < first.to
        if (!interior || t <= second.from || t >= second.to) return false
        val (low, high) = first.splitAt(s)
        val (start, end) = second.splitAt(t)
        return follows(low, start) && follows(high, end)
    }

    private fun split(curve: BSplineCurve): Double? = if (curve.points.size > curve.degree + 1) curve.knots[curve.knots.size / 2] else null

    private fun otherKnot(first: BSplineCurve, t: Double, second: BSplineCurve) =
        second.from + (t - first.from) / (first.to - first.from) * (second.to - second.from)

    private fun patch(curve: BSplineCurve, degree: Int): List<Vec3> {
        val coordinates = curve.points.flatMap { listOf(it.x, it.y, it.z) }.toDoubleArray()
        val net = BernsteinPatch(curve.degree, 0, TraceNumbers.AXES, coordinates).elevated(degree, 0)
        return net.c.toList().chunked(TraceNumbers.AXES) { (x, y, z) -> Vec3(x, y, z) }
    }
}
