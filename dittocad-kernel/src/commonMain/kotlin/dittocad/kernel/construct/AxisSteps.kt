package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign

/** A torus's [face] offset to its axis or past it: it ends in a point there, and the wall over the edge past that closes to it. */
internal class AxisSteps(private val body: Body, private val face: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val steps = NormalSteps(body, face, asked)

    fun moved(distance: Double): Body? {
        val torus = face.surface as? Torus ?: return null
        val advance = if (face.forward) distance else -distance
        val landing = torus.copy(minor = torus.minor + advance)
        val uses = face.loops.singleOrNull()?.coedges ?: unmet()
        val sunk = uses.singleOrNull { !it.edge.isClosed && reachesAxis(it.edge, torus, distance) } ?: unmet()
        val stops = listOf(sunk.startVertex, sunk.endVertex).associateWith { onAxis(it.position, torus, distance) ?: unmet() }
        val (foot, tip) = ends(stops.values.toList(), landing)
        val ridge = if (foot === tip) emptyList() else listOf(straight(foot, tip))
        val short = stops.keys.associateWith { listOf(straight(it, foot)) }
        val rails = uses.map { it.startVertex }.associateWith { v ->
            short[v]?.plus(ridge) ?: listOf(NormalSteps.rail(v, face.normalAt(v.position) * distance))
        }
        val tops = (uses - sunk).associateWith { top(it, rails, advance) }
        val walls = uses.mapIndexed { i, use ->
            val name = FaceName("${face.name.value}~step$i")
            tops[use]?.let { (top, sheet) -> wall(use, rails, top, sheet, name) }
                ?: wall(use, short, null, pointed(use.edge, foot.position), name)
        }
        val cap = Face(landing, face.forward, listOf(Loop(tops.values.map { it.first })), face.name, face.origins)
        return CrossingWalls(body, face, tolerance).join(listOf(cap), walls, emptyMap(), distance > 0.0)
    }

    /** Where the wall that closes to the axis ends, at both [stops], and where the face on [landing] does: one vertex if in one place. */
    private fun ends(stops: List<Vec3>, landing: Torus): Pair<Vertex, Vertex> {
        val (from, to) = stops
        val tip = landing.closings().map { it.point }.minByOrNull { it.distanceTo(from) }?.let(::Vertex)
        if (tip == null || from.distanceTo(to) > tolerance.linear) unmet()
        return (if (tip.position.distanceTo(from) <= tolerance.linear) tip else Vertex(from)) to tip
    }

    /** The wall on [sheet] from [use] up its [rails] to [top], or to the point they end in where it has none. */
    private fun wall(use: Coedge, rails: Map<Vertex, List<Coedge>>, top: Coedge?, sheet: Surface, name: FaceName): Face {
        val up = rails.getValue(use.endVertex)
        val back = rails.getValue(use.startVertex).asReversed().map(Coedge::reversed)
        val over = top?.edge?.midpoint ?: up.last().endVertex.position
        return Face(sheet, facing(use, over, sheet), listOf(Loop(listOf(use) + up + listOfNotNull(top?.reversed()) + back)), name)
    }

    // Along the tube the way to the axis is longest where an edge stands highest or lowest.
    private fun reachesAxis(edge: Edge, torus: Torus, distance: Double): Boolean =
        (edge.curve.extremes(torus.frame.z, edge.start, edge.end) + edge.start + edge.end)
            .all { onAxis(edge.curve.point(it), torus, distance) != null }

    /** Where the normal of the face at [point] comes to the axis of [torus] within the [distance] offset, null where it does not. */
    private fun onAxis(point: Vec3, torus: Torus, distance: Double): Vec3? {
        val way = face.normalAt(point) * distance.sign
        val out = (point - torus.frame.origin).let { it - torus.frame.z * (it dot torus.frame.z) }
        val inward = -(way dot out)
        val reach = if (inward > 0.0) (out dot out) / inward else return null
        return (point + way * reach).takeIf { reach <= abs(distance) + tolerance.linear }
    }

    /** The edge over [use] on the face offset by [advance], between the ends of its [rails], with the surface of the wall under it. */
    private fun top(use: Coedge, rails: Map<Vertex, List<Coedge>>, advance: Double): Pair<Coedge, Surface> {
        val edge = use.edge
        val (rim, sheet) = (edge.curve as? Circle)?.let { steps.circular(it, advance) } ?: unmet()
        val (a, b) = listOf(edge.startVertex, edge.endVertex).map { rails.getValue(it).last().endVertex }
        val at = { end: Vertex, near: Double -> near + wrapped(rim.parameter(end.position) - near, -PI, TWO_PI) }
        return Coedge(Edge(rim, at(a, edge.start), at(b, edge.end), a, b), use.forward) to sheet
    }

    private fun straight(from: Vertex, to: Vertex): Coedge = (to.position - from.position).let { way ->
        Coedge(Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to), true)
    }

    /** The straight lines from each point of [edge] to [tip]. */
    private fun pointed(edge: Edge, tip: Vec3): BSplineSurface {
        val base = edge.curve.asSpline(edge.start, edge.end, tolerance.linear)
        val weights = base.weights?.map { listOf(it, it) }
        return BSplineSurface(base.degree, 1, base.knots, listOf(0.0, 0.0, 1.0, 1.0), base.points.map { listOf(it, tip) }, weights)
    }

    /** Whether the wall on [sheet] from [use] up to [over] faces the way the sheet does. */
    private fun facing(use: Coedge, over: Vec3, sheet: Surface): Boolean {
        val edge = use.edge
        val outward = edge.curve.derivative((edge.start + edge.end) / 2) cross (over - edge.midpoint)
        return ((sheet.normal(sheet.parameters(edge.midpoint)) dot outward) > 0.0) == use.forward
    }
}
