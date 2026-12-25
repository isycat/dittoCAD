package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/** Edges of [body] taken on or back along their curves to where they meet other faces, and loops closed with them. */
internal class EdgeRuns(private val body: Body, private val tolerance: Tolerance) {
    /** The loop [uses] make in their order, each gap between one and the next closed with edges of [spare], taken from it. */
    fun joined(uses: List<Coedge>, spare: MutableList<Edge>): Loop? {
        if (uses.isEmpty()) return null
        val loop = ArrayList<Coedge>()
        uses.forEachIndexed { i, use ->
            loop += use
            val next = uses[(i + 1) % uses.size].startVertex
            while (loop.last().endVertex !== next) {
                val at = loop.last().endVertex
                val edge = spare.firstOrNull { it.startVertex === at || it.endVertex === at }?.also(spare::remove) ?: return null
                loop += Coedge(edge, edge.startVertex === at)
            }
        }
        return Loop(loop)
    }

    /** The parameter of [point] on the curve of [edge], on the turn nearest its end [at]. */
    fun along(edge: Edge, at: Vertex, point: Vec3): Double {
        val from = if (edge.startVertex === at) edge.start else edge.end
        val raw = edge.curve.parameter(point)
        val period = edge.curve.period ?: return raw
        return from + wrapped(raw - from, -period / 2, period)
    }

    /** [edge], its end [at] taken to [to] along its curve; null where [to] lies past its other end. */
    fun ended(edge: Edge, at: Vertex, to: Vertex): Edge? {
        val t = along(edge, at, to.position)
        return if (edge.startVertex === at) {
            if (t < edge.end) Edge(edge.curve, t, edge.end, to, edge.endVertex) else null
        } else {
            if (t > edge.start) Edge(edge.curve, edge.start, t, edge.startVertex, to) else null
        }
    }

    /** Where [curve] comes to [surface] nearest [at]; null where it never does. */
    fun nearest(curve: Curve, surface: Surface, at: Vec3): Vec3? = contacts(curve, surface, at).minByOrNull { it.distanceTo(at) }

    /** Where [curve] comes to [surface], looked for past [at] as far as the body is large, or no farther than [within] or than it was drawn. */
    fun contacts(curve: Curve, surface: Surface, at: Vec3, within: Double? = null): List<Vec3> {
        val from = curve.parameter(at)
        val reach = curve.period?.let { it / 2 } ?: within ?: body.bounds.size.length
        val drawn = drawn(curve)
        val over = { range: ClosedFloatingPointRange<Double> ->
            curveSurfaceContact(curve, range.start, range.endInclusive, surface, tolerance)
        }
        // Past its ends a traced curve can be followed only as far as its surfaces go on meeting.
        // A curve from a point where its surfaces touch lies on neither of them past its own span.
        val contact = when {
            drawn == null -> over(from - reach..from + reach)
            within != null || curve is BSplineCurve || curve is TouchingBranch -> over(drawn)
            else -> outcomeOf { over(from - reach..from + reach) }.orNull() ?: over(drawn)
        }
        return contact.takeIf { !it.liesOnSurface }?.parameters?.map(curve::point).orEmpty()
    }

    /** The stretch [curve] was drawn or traced over; null for one that runs on by its formula. */
    private fun drawn(curve: Curve): ClosedFloatingPointRange<Double>? = when (curve) {
        is BSplineCurve -> curve.from..curve.to
        is IntersectionCurve -> 0.0..curve.trace.lengths.last()
        is ContactCurve -> drawn(curve.spine)
        is TouchingBranch -> 0.0..curve.span
        else -> null
    }
}
