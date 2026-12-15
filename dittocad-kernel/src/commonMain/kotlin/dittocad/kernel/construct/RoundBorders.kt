package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex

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
}
