package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.branchThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class RoundBorders(private val tolerance: Tolerance) {
    fun crossing(first: Surface, second: Surface, a: Vertex, b: Vertex): Curve? {
        val ends = listOf(a.position, b.position)
        val box = Aabb.of(ends).grown(a.position.distanceTo(b.position))
        return branchThrough(first, second, tolerance, box, ends)?.curves?.singleOrNull()
    }

    fun between(curve: Curve, a: Vertex, b: Vertex, kept: Edge? = null): Coedge? {
        if (a.position.distanceTo(b.position) <= tolerance.linear) return null
        val from = curve.parameter(a.position)
        val to = curve.parameter(b.position)
        val period = curve.period
        val span = when {
            period == null -> to - from
            kept == null -> wrapped(to - from, -period / 2, period)
            else -> wrapped(to - from, 0.0, period)
        }
        if (span == 0.0 || !span.isFinite()) return null
        // A continued edge keeps its direction and its turn, including a major arc.
        if (kept != null) {
            val changesTurn = period != null && kotlin.math.abs(span - (kept.end - kept.start)) >= period / 2
            if (span < 0.0 || changesTurn) return null
        }
        return if (span > 0) Coedge(Edge(curve, from, from + span, a, b), true) else Coedge(Edge(curve, from + span, from, b, a), false)
    }

    /** The edge the two surfaces meet in from their crossing [a] to [b], where they touch: straight on once nothing parts them. */
    fun touching(first: Surface, second: Surface, a: Vertex, b: Vertex): Edge? {
        val box = Aabb.of(listOf(a.position, b.position)).grown(a.position.distanceTo(b.position))
        val met = (intersect(first, second, tolerance, box) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        val off = { curve: Curve, at: Vertex -> curve.point(curve.parameter(at.position)).distanceTo(at.position) }
        val curve = met.filter { off(it, a) <= tolerance.linear }.minByOrNull { off(it, b) } ?: return null
        val rest = (curve.point(curve.parameter(b.position)) + b.position) / 2.0
        val touch = listOf(first, second).all { abs(it.signedDistance(rest)) <= tolerance.linear }
        return if (touch) between(curve, a, b)?.edge?.let { pinned(it, Tolerance.DEFAULT.linear) } else null
    }

    /**
     * [edge] ending exactly at its corners. Two faces that all but touch near a corner part from the curve they meet in
     * there by less than a file fits its edges, and the edge goes straight on to the corner between them.
     */
    fun pinned(edge: Edge, fit: Double = tolerance.linear): Edge {
        val (start, end) = edge.startVertex.position to edge.endVertex.position
        val off = { t: Double, at: Vec3 -> edge.curve.point(t).distanceTo(at) }
        if (maxOf(off(edge.start, start), off(edge.end, end)) <= tolerance.linear) return edge
        val spline = edge.curve.asSpline(edge.start, edge.end, fit)
        val points = listOf(start) + spline.points.drop(1).dropLast(1) + end
        val put = BSplineCurve(spline.degree, spline.knots, points, spline.weights)
        return Edge(put, put.from, put.to, edge.startVertex, edge.endVertex)
    }
}
