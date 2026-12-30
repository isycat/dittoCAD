package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/**
 * A volume swept to a hair short of where edges of its flat far [end] close up, taken the rest of the way: the edges
 * [hairs] closed to points, and the end moved on to where the sides' edges either side of each meet, its corners run on
 * along those edges, so a cone that closes there ends at its own apex.
 */
internal class ClosedEnds(
    private val body: Body,
    private val end: FaceName,
    private val hairs: List<Edge>,
    private val tolerance: Tolerance,
) {
    /** The volume so [body], the edges [closed] there, and how much [farther] its end went, nothing where it closed as it stood. */
    class Closed(val body: Body, val closed: List<Edge>, val farther: Double)

    private val flat = checkNotNull(body.faceCalled(end))
    private val normal = flat.normalAt(flat.edges.first().midpoint)

    /**
     * The volume closed, or its end taken on by [most] where that is short of where the first of [hairs] closes. Null where
     * two of the edges that close share a corner, or one runs round a surface's own tip that is not reached exactly.
     */
    fun result(most: Double): Closed? {
        val farther = hairs.map { closesAfter(it) }.takeIf { null !in it }?.filterNotNull()?.minOrNull() ?: return asItStands()
        if (farther > most) return lifted(body, most)?.let { Closed(it, emptyList(), most) }
        // Edges of other lengths that close at the same level close with them.
        val closed = flat.edges.filter { it in hairs || (gapAfter(it, farther) ?: return@filter false) <= tolerance.linear }
        if (!Hairs.apart(closed)) return null
        return lifted(EdgeCollapses(body, closed).result(), farther)?.let { Closed(it, closed, farther) } ?: asItStands()
    }

    private fun asItStands(): Closed? {
        val tipped = hairs.any { edge -> body.facesOn(edge).any { it.surface.ends().isNotEmpty() } }
        if (tipped || !Hairs.apart(hairs)) return null
        return Closed(if (hairs.isEmpty()) body else EdgeCollapses(body, hairs).result(), hairs, 0.0)
    }

    /** How far on the sides' edges at the two corners of [edge] come to one point; null where they are not straight or do not. */
    private fun closesAfter(edge: Edge): Double? {
        val closing = closing(edge) ?: return null
        val on = ((edge.endVertex.position - edge.startVertex.position) dot closing) / (closing dot closing)
        return on.takeIf { it > 0.0 && checkNotNull(gapAfter(edge, it)) <= tolerance.linear }
    }

    /** How far apart the corners of [edge] are [on] farther along the normal; null where the sides' edges there are not straight. */
    private fun gapAfter(edge: Edge, on: Double): Double? =
        closing(edge)?.let { (edge.endVertex.position - edge.startVertex.position - it * on).length }

    /** The way the corners of [edge] come together, per length along the normal. */
    private fun closing(edge: Edge): Vec3? {
        if (edge.isClosed) return null
        return (rising(body, flat, edge.startVertex) ?: return null) - (rising(body, flat, edge.endVertex) ?: return null)
    }

    /** The way along the one straight edge that rises to [corner] of [top] from the sides, per length along the normal. */
    private fun rising(of: Body, top: Face, corner: Vertex): Vec3? =
        of.edgesEnding(corner).filter { it !in top.edges }.map { risingAlong(it) ?: return null }.reduceOrNull { one, other ->
            if ((one - other).length <= tolerance.angular) one else return null
        }

    private fun risingAlong(edge: Edge): Vec3? = (edge.curve as? Line)?.direction?.let { way ->
        (way dot normal).takeIf { it != 0.0 }?.let { way / it }
    }

    /** [of] with its end [by] farther along the normal, its corners run on along the sides' edges; null where they are not straight. */
    private fun lifted(of: Body, by: Double): Body? {
        val top = checkNotNull(of.faceCalled(end))
        val corners = top.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            .associateWith { raised(of, top, it, by) ?: return null }
        val made = LinkedHashMap<Edge, Edge>()
        for (edge in top.edges) made[edge] = levelled(edge, of.facesOn(edge).single { it !== top }, by, corners) ?: return null
        for (corner in corners.keys) {
            for (edge in of.edgesEnding(corner)) made.getOrPut(edge) { runOn(edge, corners) }
        }
        val plane = (top.surface as Plane).let { Plane(it.frame.copy(origin = it.frame.origin + normal * by)) }
        val affected = LinkedHashSet<Face>().apply {
            add(top)
            made.keys.forEach { addAll(of.facesOn(it)) }
        }
        val changed = affected.associateWith { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(made[it.edge] ?: it.edge, it.forward) }) }
            val updated = if (face === top) Face(plane, face.forward, loops, face.name, face.origins) else face.withLoops(loops)
            listOf(updated)
        }
        return if (of.motion == null) {
            carriedBody(of, changed, emptyList())
        } else {
            Body(of.faces.flatMap { changed[it] ?: listOf(it) }, of.motion)
        }
    }

    /** Where [corner] of [top] is [by] farther along the normal, run on along the sides' edges there; null where one is not straight. */
    private fun raised(of: Body, top: Face, corner: Vertex, by: Double): Vertex? {
        val ends = of.edgesEnding(corner).filter { it !in top.edges }.map { edge ->
            val at = if (edge.startVertex === corner) edge.start else edge.end
            edge.curve.point(at) + (risingAlong(edge) ?: return null) * by
        }
        return ends.takeIf { it.isNotEmpty() }?.let { Vertex(it.reduce(Vec3::plus) / it.size.toDouble()) }
    }

    /** The straight side edge [edge] to where [corners] of its ends went. */
    private fun runOn(edge: Edge, corners: Map<Vertex, Vertex>): Edge {
        val (start, stop) = (corners[edge.startVertex] ?: edge.startVertex) to (corners[edge.endVertex] ?: edge.endVertex)
        val at = { from: Vertex, to: Vertex, kept: Double -> if (from === to) kept else edge.curve.parameter(to.position) }
        return Edge(edge.curve, at(edge.startVertex, start, edge.start), at(edge.endVertex, stop, edge.end), start, stop)
    }

    /** The end's [edge], along [wall], [by] farther: straight, or round a wall that turns about the normal; null along any other. */
    private fun levelled(edge: Edge, wall: Face, by: Double, corners: Map<Vertex, Vertex>): Edge? {
        val (start, stop) = corners.getValue(edge.startVertex) to corners.getValue(edge.endVertex)
        if (edge.curve is Line) {
            val way = stop.position - start.position
            return Edge(Line(start.position, way.normalized()), 0.0, way.length, start, stop)
        }
        val circle = (edge.curve as? Circle)?.takeIf { turns(wall) } ?: return null
        val centre = circle.frame.origin + normal * by
        val curve: Curve = Circle(circle.frame.copy(origin = centre), start.position.distanceTo(centre))
        val from = curve.parameter(start.position)
        val round = checkNotNull(curve.period)
        val to = if (start === stop) from + (edge.end - edge.start) else wrapped(curve.parameter(stop.position), from, round)
        return Edge(curve, from, to, start, stop)
    }

    /** Whether [wall] is round about the end's normal. */
    private fun turns(wall: Face): Boolean = when (val surface = wall.surface) {
        is Cylinder -> (surface.frame.z cross normal).length <= tolerance.angular
        is Cone -> (surface.frame.z cross normal).length <= tolerance.angular
        else -> false
    }
}
