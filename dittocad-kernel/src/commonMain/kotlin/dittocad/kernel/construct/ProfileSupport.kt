package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops

internal class ProfileSupport(
    private val body: Body,
    private val face: Face,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face>,
) {
    class Support(val side: Coedge, val wall: Face, val step: Coedge)

    fun between(sides: List<Coedge>): Support? {
        val walls = sides.associateWith { side -> neighbours(side.edge).singleOrNull { it !== face } ?: return null }
        val step = sides.singleOrNull { smoothAlong(it.edge, face, walls.getValue(it), fit) } ?: return null
        val side = sides.singleOrNull { it !== step } ?: return null
        val wall = walls.getValue(side)
        val cylinder = wall.surface as? Cylinder ?: return null
        val along = (side.edge.curve as Line).direction
        return Support(side, wall, step).takeIf { wall.forward && (along cross cylinder.frame.z).length <= fit.angular }
    }

    private class End(val old: Vertex, val next: Vertex, val use: Coedge, val top: Coedge, val arc: Edge, val extended: Edge)

    fun join(
        section: ExtrudedSteps.Section,
        rims: Map<Coedge, Coedge>,
        support: Support,
        strip: NormalSteps.Strip,
        rails: Map<Vertex, Edge>,
    ): Body? {
        val ends = section.walls
        val cuts = ends.map { (use, owner) -> cut(use, owner, rims.getValue(use), support) ?: return null }
        val edge = support.side.edge
        val line = along(edge, cuts.associate { it.old to it.next }) ?: return null
        val panel = strip.panel(FaceName("${face.name.value}~step"), rails)
        val changed = cuts.associate { it.arc to it.extended } + (edge to line)
        val tip = support.wall.replace(changed)
        val boundary = cuts.associate { it.use.edge to it.top.edge } + (edge to line) + (support.step.edge to strip.top.edge)
        val moved = Face(section.landing, face.forward, face.replace(boundary).loops, face.name, face.origins)
        val caps = cuts.associate { end ->
            val owner = ends.getValue(end.use)
            owner to extended(owner, end, rails)
        }
        return CrossingWalls(body, face, fit).join(listOf(moved), listOf(panel), caps + (support.wall to tip), true)
    }

    private fun along(edge: Edge, tips: Map<Vertex, Vertex>): Edge? {
        val a = tips[edge.startVertex] ?: return null
        val b = tips[edge.endVertex] ?: return null
        val delta = b.position - a.position
        val parallel = (delta cross (edge.curve as Line).direction).length <= fit.linear
        return if (parallel && delta.length > fit.linear) Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b) else null
    }

    private fun Face.replace(changes: Map<Edge, Edge>): Face = withLoops(
        loops.map { loop -> Loop(loop.coedges.map { use -> changes[use.edge]?.let { Coedge(it, use.forward) } ?: use }) },
    )

    private fun extended(plane: Face, end: End, rails: Map<Vertex, Edge>): Face {
        val before = end.use.startVertex === end.old
        val rail = Coedge(rails.getValue(if (before) end.use.endVertex else end.use.startVertex), before)
        val path = if (before) listOf(rail, end.top.reversed()) else listOf(end.top.reversed(), rail)
        fun section(use: Coedge) = when (use.edge) {
            end.arc -> listOf(Coedge(end.extended, use.forward))
            end.use.edge -> path
            else -> listOf(use)
        }
        return plane.withLoops(plane.loops.map { loop -> Loop(loop.coedges.flatMap(::section)) })
    }

    private fun shared(one: Coedge, other: Coedge) = listOf(one.startVertex, one.endVertex).singleOrNull {
        it === other.startVertex || it === other.endVertex
    }

    private fun cut(use: Coedge, owner: Face, top: Coedge, support: Support): End? {
        val side = support.side
        val old = shared(use, side) ?: return null
        val arc = body.edgesEnding(old).singleOrNull { candidate ->
            candidate.curve is Circle && neighbours(candidate).let { owner in it && support.wall in it }
        } ?: return null
        val first = use.edge.startVertex === old
        return clipped(top.edge, support.wall.surface as Cylinder, first)?.let { edge ->
            val next = if (first) edge.startVertex else edge.endVertex
            grow(arc, old, next)?.let { End(old, next, use, Coedge(edge, top.forward), arc, it) }
        }
    }

    private fun clipped(edge: Edge, wall: Cylinder, first: Boolean): Edge? {
        val from = if (first) edge.startVertex else edge.endVertex
        val to = if (first) edge.endVertex else edge.startVertex
        val off = { point: Vertex -> wall.frame.offAxis(point.position) - wall.radius }
        if (off(from) <= fit.linear || off(to) >= -fit.linear) return null
        val curve = edge.curve as BSplineCurve
        if (!crossesOnce(curve, wall, first)) return null
        val hit = monotoneRoot({ t -> wall.frame.offAxis(curve.point(t)) - wall.radius }, edge.start, edge.end)
        val next = Vertex(curve.point(hit))
        return if (first) Edge(curve, hit, edge.end, next, to) else Edge(curve, edge.start, hit, to, next)
    }

    // On each Bézier span that reaches the wall, the radius and tangent control vectors bound the radial derivative.
    private fun crossesOnce(curve: BSplineCurve, wall: Cylinder, first: Boolean): Boolean {
        val degree = curve.degree
        if (curve.weights != null || curve.points.size != degree * (curve.knots.distinct().size - 1) + 1) return false
        val radial = curve.points.map { wall.frame.toLocal(it).let { p -> Vec2(p.x, p.y) } }
        return radial.windowed(degree + 1, degree).all { points ->
            points.all { it.length < wall.radius } || points.zipWithNext().all { (a, b) ->
                val along = if (first) a - b else b - a
                points.all { (it dot along) > 0.0 }
            }
        }
    }

    private fun grow(arc: Edge, old: Vertex, next: Vertex): Edge? {
        val circle = arc.curve as Circle
        val at = circle.parameter(next.position)
        val longer = if (arc.startVertex === old) {
            Edge(circle, arc.start - (arc.start - at).mod(TWO_PI), arc.end, next, arc.endVertex)
        } else {
            Edge(circle, arc.start, arc.end + (at - arc.end).mod(TWO_PI), arc.startVertex, next)
        }
        return longer.takeIf { it.end - it.start < TWO_PI - fit.angular && it.endGap <= fit.linear }
    }
}
