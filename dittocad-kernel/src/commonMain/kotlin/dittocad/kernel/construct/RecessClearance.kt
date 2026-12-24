package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate

internal class RecessClearance(private val wall: Double, private val fit: Tolerance) {
    private val clearance = wall - fit.linear

    fun covers(lid: Face, loops: List<Loop>): Boolean {
        val edges = loops.flatMap { it.coedges.map { use -> use.edge } }
        val tree = BoxTree(edges.map { it.bounds })
        val clear = lid.edges.all { edge ->
            val near = tree.overlapping(edge.bounds, clearance)
            val curve = trimmed(edge)
            near.all { apart(curve, trimmed(edges[it])) }
        }
        return clear && loops.all { lid.locate(it.coedges.first().edge.midpoint, fit) == Containment.INSIDE }
    }

    private fun trimmed(edge: Edge) = edge.curve.asSpline(edge.start, edge.end, fit.linear)

    private fun apart(a: BSplineCurve, b: BSplineCurve): Boolean {
        val first = Aabb.of(a.points)
        val second = Aabb.of(b.points)
        if (!first.overlaps(second, clearance)) return true
        val large = first.size.length >= second.size.length
        val longer = if (large) a else b
        val shorter = if (large) b else a
        if (separated(longer, shorter)) return true
        return maxOf(first.size.length, second.size.length) > fit.linear && divided(longer, shorter)
    }

    private fun divided(longer: BSplineCurve, shorter: BSplineCurve): Boolean {
        val mid = longer.from + (longer.to - longer.from) / 2
        if (mid <= longer.from || mid >= longer.to) return false
        val (left, right) = longer.splitAt(mid)
        return apart(left, shorter) && apart(right, shorter)
    }

    // Projection onto any separating axis bounds the gap between the full control hulls.
    private fun separated(a: BSplineCurve, b: BSplineCurve): Boolean {
        val chord = a.points.last() - a.points.first()
        val p = b.points.first() - a.points.first()
        val v = if (chord.length == 0.0) p else p - chord * ((p dot chord) / (chord dot chord)).coerceIn(0.0, 1.0)
        if (v.length == 0.0) return false
        val gap = b.points.minOf { it dot v } - a.points.maxOf { it dot v }
        return gap >= clearance * v.length
    }
}
