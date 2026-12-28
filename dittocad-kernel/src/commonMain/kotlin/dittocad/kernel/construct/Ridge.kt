package dittocad.kernel.construct

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.round

private const val CORNERS = 4

internal fun Body.sharpRidge(picks: Set<FaceName>, tolerance: Tolerance): Body? {
    val upright = faceOfName(picks.singleOrNull() ?: return null) ?: return null
    if (!upright.forward || upright.surface !is Cylinder || upright.edges.size != CORNERS) return null
    if (Rounds.roundOf(this, upright.name, tolerance)?.standsAlone() != true) return null
    val (sides, caps) = facesBeside(upright).partition { it.surface is Plane }
    val rolled = caps.size == 2 && caps.all { !it.forward && (it.surface is Pipe || it.surface is BSplineSurface) }
    if (sides.size != 2 || !rolled) return null
    return tried { Ridge(this, upright, sides, tolerance.over(this)).remove(caps) }
}

private fun Round.standsAlone(): Boolean = rails.size == 2 && chain.all { it == face } && rails.all { it.curve is Line }

private class Ridge(private val body: Body, private val upright: Face, private val sides: List<Face>, private val fit: Tolerance) {
    private val moved = mutableMapOf<Vertex, Vertex>()
    private val edges = mutableMapOf<Edge, Edge>()
    private val pipes = mutableMapOf<Face, Pipe>()
    private val axis = meetings(sides.first().surface, sides.last().surface).single() as Line

    fun remove(caps: List<Face>): Body {
        val ends = caps.map { roll(it) }
        val points = ends.flatten().sortedBy { axis.parameter(it.position) }
        val sharp = span(axis, points[1], points[2])
        val stops = caps.map { edges.getValue(edge(it, upright)) }
        check(stops.all { stop -> listOf(stop.startVertex, stop.endVertex).count { it === points[1] || it === points[2] } == 1 })
        val pieces = stops + sharp
        val changed = edges.keys.flatMapTo(LinkedHashSet()) { body.facesOn(it) } - upright
        val replaced = changed.associateWith { face ->
            val surface = pipes[face]
            val loops = face.loops.map { loop -> Loop(loop.coedges.flatMap { replace(it, pieces) }) }
            listOf(Face(surface ?: face.surface, surface == null && face.forward, loops, face.name, face.origins))
        }
        return carriedBody(body, replaced + (upright to emptyList()), emptyList())
    }

    private fun replace(use: Coedge, pieces: List<Edge>): List<Coedge> {
        val start = moved[use.startVertex] ?: use.startVertex
        edges[use.edge]?.let { return listOf(Coedge(it, it.startVertex === start)) }
        if (use.edge !in upright.edges) return listOf(use)
        val end = moved.getValue(use.endVertex)
        val first = axis.parameter(start.position)
        val last = axis.parameter(end.position)
        val between = minOf(first, last)..maxOf(first, last)
        val path = pieces.filter { it.start in between && it.end in between }.sortedBy { it.start }
        return if (first < last) path.map { Coedge(it, true) } else path.asReversed().map { Coedge(it, false) }
    }

    private class End(val centre: Vec3, val foot: Vertex, val tip: Vertex)

    // The rolling centre stays one radius from both the sharp line and the wall.
    private fun roll(cap: Face): List<Vertex> {
        val beside = body.facesBeside(cap) - upright
        val wall = beside.single { it.surface is Plane || it.surface is Cone }
        val runs = beside - wall
        check(cap.edges.size == CORNERS && runs.size == 2)
        val radius = (edge(cap, runs.first()).curve as Circle).radius
        check(abs(radius - (upright.surface as Cylinder).radius) <= fit.linear)
        if (wall.surface is Plane) {
            val facing = sides.map { normal(it) dot normal(wall) }
            // The contact runs one way along the ridge and stays on the outside of the bend.
            check(facing.any { abs(it) <= fit.angular } && facing.any { it > fit.angular })
        }
        val offset = wall.away(radius)
        val ends = sides.map { side ->
            val run = runs.single { side in body.facesBeside(it) }
            reach(side, run, cap, wall, radius)
        }
        val (a, b) = ends
        val sleeve = Cylinder(Frame.fromZ(axis.origin, axis.direction), radius)
        val full = through(sleeve, offset, a.centre, b.centre)
        val from = full.parameter(a.centre)
        val to = full.near(from, b.centre)
        val low = minOf(from, to)
        val high = maxOf(from, to)
        // The opposite half of a closed spine can be just as close to the sharp edge.
        val spine = when (full) {
            is IntersectionCurve -> full.between(low, high)
            is Ellipse, is Circle -> full.asSpline(low, high, fit.linear)
            else -> error("The roll has no curved centre line")
        }
        val start = spine.parameter(a.centre)
        val finish = spine.parameter(b.centre)
        pipes[cap] = Pipe(spine, radius, wall.surface, -PI)
        edges[edge(cap, wall)] = span(ContactCurve(spine, wall.surface), a.foot, b.foot, start, finish)
        edges[edge(cap, upright)] = span(axis, a.tip, b.tip)
        return ends.map { it.tip }
    }

    private fun reach(side: Face, run: Face, cap: Face, wall: Face, radius: Double): End {
        RoundWork.ridgeEnds++
        val across = edge(cap, run)
        val circle = across.curve as Circle
        check(!run.forward && abs(circle.radius - radius) <= fit.linear)
        check(wall.surface is Plane || (wall.surface is Cone && wall.forward))
        val shift = normal(side) * radius
        val path = Line(axis.origin + shift, axis.direction)
        val extent = upright.bounds.grown(radius).corners.map { path.parameter(it) }
        val roots = curveSurfaceContact(path, extent.min(), extent.max(), wall.away(radius), Tolerance.DEFAULT)
        val centre = path.point(roots.parameters.single())
        val tip = Vertex(centre - shift)
        val foot = Vertex(centre - wall.surface.gradient(centre) * wall.surface.signedDistance(centre))
        val x = tip.position - centre
        val y = foot.position - centre
        val arc = Circle(Frame(centre, x.normalized(), ((x cross y) cross x).normalized()), radius)
        edges[across] = span(arc, tip, foot)
        val along = edge(side, run)
        val rail = edge(wall, run)
        val before = common(along, across)
        val contact = common(rail, across)
        moved[before] = tip
        moved[contact] = foot
        if (run.surface is Cylinder && wall.surface is Plane) {
            edges[along] = span(along.curve as Line, tip, far(along, before))
            edges[rail] = span(rail.curve as Line, foot, far(rail, contact))
        } else {
            check(run.surface is BSplineSurface || run.surface is Pipe)
            val stop = run.edges.single { it !== across && it.curve is Circle }
            val other = (stop.curve as Circle).frame.origin
            val spine = through(wall.away(radius), side.away(radius), centre, other)
            pipes[run] = Pipe(spine, radius, wall.surface, -PI)
            edges[along] = continued(spine, side, centre, tip, far(along, before))
            edges[rail] = continued(spine, wall, centre, foot, far(rail, contact))
        }
        return End(centre, foot, tip)
    }

    private fun continued(spine: Curve, face: Face, centre: Vec3, start: Vertex, end: Vertex): Edge {
        val contact = ContactCurve(spine, face.surface)
        val from = spine.parameter(centre)
        return span(contact, start, end, from, contact.near(from, end.position))
    }

    private fun meetings(a: Surface, b: Surface): List<Curve> =
        (intersect(a, b, Tolerance.DEFAULT, upright.bounds) as SurfaceIntersection.Curves).curves

    private fun through(a: Surface, b: Surface, start: Vec3, end: Vec3): Curve = meetings(a, b).single { curve ->
        listOf(start, end).all { p -> curve.point(curve.parameter(p)).distanceTo(p) <= fit.linear }
    }

    private fun Face.away(radius: Double) = surface.offset(if (forward) radius else -radius)

    private fun normal(face: Face) = face.normalAt(face.edges.first().midpoint)

    private fun Curve.near(from: Double, p: Vec3): Double {
        val to = parameter(p)
        return period?.let { to + it * round((from - to) / it) } ?: to
    }

    private fun edge(a: Face, b: Face): Edge = a.edges.single { b in body.facesOn(it) }

    private fun common(a: Edge, b: Edge): Vertex = listOf(a.startVertex, a.endVertex).single { it === b.startVertex || it === b.endVertex }

    private fun far(edge: Edge, end: Vertex) = if (edge.startVertex === end) edge.endVertex else edge.startVertex

    private fun span(
        curve: Curve,
        a: Vertex,
        b: Vertex,
        start: Double = curve.parameter(a.position),
        end: Double = curve.near(start, b.position),
    ): Edge {
        check(curve.point(start).distanceTo(a.position) <= fit.linear && curve.point(end).distanceTo(b.position) <= fit.linear)
        return if (start < end) Edge(curve, start, end, a, b) else Edge(curve, end, start, b, a)
    }
}
