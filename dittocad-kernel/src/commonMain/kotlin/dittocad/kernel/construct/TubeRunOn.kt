package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.joinedEnds
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

/** A corner's B-spline [face] offset out on the torus it stands for, walled but at the end that is not square to, where it runs on. */
internal class TubeRunOn(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    fun moved(distance: Double): Body? {
        val patch = face.surface as? BSplineSurface ?: return null
        val uses = face.loops.singleOrNull()?.coedges.orEmpty()
        val tube = uses.indices.mapNotNull { tubeFrom(uses.drop(it) + uses.take(it)) }
            .filter { patch.liesOn(it.torus, Tolerance(LOOSEST_FIT)) }
            .minByOrNull { tube -> uses.maxOf { abs(tube.torus.signedDistance(it.edge.midpoint)) } }
        val middle = uses.firstOrNull()?.edge?.midpoint
        val grows = middle != null && tube != null && distance > 0.0 && (face.normalAt(middle) dot tube.torus.gradient(middle)) > 0.0
        return tube?.takeIf { grows && it.turnsOff }?.let { Offset(it, it.torus.copy(minor = it.torus.minor + distance)).made() }
    }

    /** The torus whose tube leaves the first of [uses] square to it and comes to the middle of the end across from it. */
    private fun tubeFrom(uses: List<Coedge>): Tube? {
        val (ends, sides) = uses.partition { it.edge.curve is Circle }
        val (near, far) = listOf(uses.first(), uses[uses.size / 2]).map { it.edge.curve as? Circle }
        val paired = ends.size == 2 && sides.size == 2
        if (!paired || near == null || far == null) return null
        val way = far.frame.origin - near.frame.origin
        val across = near.frame.z cross way
        if (across.length <= tolerance.linear || abs(near.radius - far.radius) > tolerance.linear) return null
        val axis = across.normalized()
        val inward = axis cross near.frame.z
        val major = (way dot way) / (2 * (way dot inward))
        val torus = Torus(Frame.fromZ(near.frame.origin + inward * major, axis), abs(major), near.radius)
        // An end no further off square than the patch may lie off the torus is square to it as nearly as the file says.
        return Tube(torus, uses, abs((torus.frame.origin - far.frame.origin) dot far.frame.z) > LOOSEST_FIT)
    }

    /** The [torus] of a round, the [uses] of its edges from the end it is square to on, and whether it [turnsOff] the other's section. */
    private class Tube(val torus: Torus, val uses: List<Coedge>, val turnsOff: Boolean)

    /** A point moving at [rate], and the [way] from it, turning at [turn]. */
    private class Ray(val point: Vec3, val rate: Vec3, val way: Vec3, val turn: Vec3 = Vec3.ZERO)

    /** One side of the round, [along] it from the wall's end on, and the edge [on] from there of the fillet it runs on over. */
    private class Side(val along: Coedge, val on: Coedge)

    /** The wall's [sheet] over a side, its foot along the round and the edge [under] past it, up its [rail] to the [rim]. */
    private class Wall(val side: Side, val rail: Coedge, val rim: Coedge, val under: Coedge, val rest: Coedge, val sheet: BSplineSurface) {
        val loop = Loop(listOf(side.along, under, rim.reversed(), rail.reversed()))
        val pieces = listOf(under, rest).let { if (side.on.forward) it else it.asReversed().map(Coedge::reversed) }
    }

    private inner class Offset(private val tube: Tube, private val landing: Torus) {
        private val near = tube.uses.first()
        private val far = tube.uses[2]
        private val next = beside(far.edge, face).takeIf { it.surface is Cylinder } ?: unmet()

        fun made(): Body {
            val round = next.loops.map { it.coedges }.single { loop -> loop.any { it.edge === far.edge } }
            val at = round.indexOfFirst { it.edge === far.edge }
            val up = wall(Side(tube.uses[1], round[(at + 1) % round.size]))
            val back = wall(Side(tube.uses.last().reversed(), round[(at + round.size - 1) % round.size].reversed()))
            val top = near.edge.run {
                val ends = listOf(startVertex, endVertex).map { (if (near.startVertex === it) back else up).rail.endVertex }
                Coedge(Edge((curve as Circle).copy(radius = landing.minor), start, end, ends.first(), ends.last()), near.forward)
            }
            val foot = foot(up.rim.endVertex, back.rim.endVertex)
            val cap = Face(landing, true, listOf(Loop(listOf(top, up.rim, foot, back.rim.reversed()))), face.name, face.origins)
            // A circle runs round its frame's z, so the wall inside the way it is used faces against it.
            val standing = Loop(listOf(near, up.rail, top.reversed(), back.rail.reversed()))
            val walls = listOf(
                Face(Plane((near.edge.curve as Circle).frame), !near.forward, listOf(standing), named(0)),
                Face(up.sheet, true, listOf(up.loop), named(1)),
                Face(back.sheet, false, listOf(back.loop.reversed()), named(2)),
            )
            val split = listOf(up, back).associate { it.side.on.edge to it.pieces }
            val cut = listOf(up, back).associate { it.side.on.edge to it.pieces.filter { piece -> piece.edge === it.rest.edge } }
            val end = far.edge to listOf(if (far.forward) foot else foot.reversed())
            val kept = split.keys.map { beside(it, next) }.distinct().associateWith { listOf(swapped(it, split)) }
            return carriedBody(body, kept + (next to listOf(swapped(next, cut + end))) + (face to listOf(cap)), walls)
        }

        private fun named(index: Int) = FaceName("${face.name.value}~step$index")

        private fun beside(edge: Edge, of: Face): Face = body.facesOn(edge).singleOrNull { it !== of } ?: unmet()

        private fun swapped(of: Face, pieces: Map<Edge, List<Coedge>>): Face {
            val loops = of.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        val now = pieces[use.edge] ?: return@flatMap listOf(use)
                        if (use.forward) now else now.asReversed().map(Coedge::reversed)
                    },
                )
            }
            return Face(of.surface, of.forward, loops, of.name, of.origins)
        }

        /** The wall over [side], square to the faces it leaves, up to the offset torus and out to where that comes down to the edge. */
        private fun wall(side: Side): Wall {
            val on = side.on.edge
            val line = on.curve as? Line ?: unmet()
            val from = side.on.startVertex.position
            val out = if (side.on.forward) line.direction else -line.direction
            val length = reach(from, out).takeIf { it < on.end - on.start } ?: unmet()
            val stop = Vertex(from + out * length)
            // Both stretches run at one speed where they meet, so that the wall is smooth there.
            val along = { t: Double -> ray(side.along, t, beside(side.along.edge, face)) }
            val speed = along(1.0).rate.length
            val past = beside(on, next)
            val beyond = { t: Double -> (from + out * (t * speed)).let { Ray(it, out * speed, past.normalAt(it)) } }
            val (foot, crest, rim) = curves(along, 1.0).zip(curves(beyond, length / speed)) { a, b -> joinedEnds(null, a, b) ?: unmet() }
            val net = foot.points.zip(crest.points) { a, b -> listOf(a, b) }
            val sheet = BSplineSurface(foot.degree, 1, foot.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
            val corner = side.along.startVertex
            val rail = NormalSteps.rail(corner, rim.points.first() - corner.position)
            val top = Edge(rim, rim.knots.first(), rim.knots.last(), rail.endVertex, stop)
            val at = line.parameter(stop.position)
            val pieces = listOf(Edge(line, on.start, at, on.startVertex, stop), Edge(line, at, on.end, stop, on.endVertex))
            val (under, rest) = (if (side.on.forward) pieces else pieces.asReversed()).map { Coedge(it, side.on.forward) }
            return Wall(side, rail, Coedge(top, true), under, rest, sheet)
        }

        /** The foot of [rays] up to the parameter [to], the points the offset tube's radius up them, and where they meet the torus. */
        private fun curves(rays: (Double) -> Ray, to: Double): List<BSplineCurve> {
            val ways = listOf<(Ray) -> Pair<Vec3, Vec3>>(
                { it.point to it.rate },
                { it.point + it.way * landing.minor to it.rate + it.turn * landing.minor },
                ::landed,
            )
            val rails = ways.map { way -> { t: Double -> way(rays(t)).first } to { t: Double -> way(rays(t)).second } }
            return hermitesThrough(rails, 0.0, to, tolerance.linear / FIT_MARGIN)
        }

        /** Where the offset torus meets the fillet it runs on over, between the ends of its rims. */
        private fun foot(from: Vertex, to: Vertex): Coedge {
            val out = (from.position - far.startVertex.position).normalized()
            val curve = curves({ t -> ray(far, t, next).let { Ray(it.point, it.rate, out) } }, 1.0).last()
            return Coedge(Edge(curve, 0.0, 1.0, from, to), true)
        }

        /** The normal of [on] at the share [t] of [use] along it. */
        private fun ray(use: Coedge, t: Double, on: Face): Ray {
            val span = use.endParameter - use.startParameter
            val at = use.startParameter + span * t
            val point = use.edge.curve.point(at)
            val rate = use.edge.curve.derivative(at) * span
            val way = on.normalAt(point)
            val turn = on.surface.hessian(point) * rate
            return Ray(point, rate, way, if ((way dot on.surface.gradient(point)) > 0.0) turn else -turn)
        }

        /** Where [ray] meets the offset torus, and the rate that point moves at. */
        private fun landed(ray: Ray): Pair<Vec3, Vec3> {
            val length = reach(ray.point, ray.way)
            val point = ray.point + ray.way * length
            val moving = ray.rate + ray.turn * length
            val normal = landing.gradient(point)
            return point to moving - ray.way * ((normal dot moving) / (normal dot ray.way))
        }

        // Newton's method from the torus's width away comes down to the outermost meeting, and is there once it comes no nearer.
        private fun reach(from: Vec3, way: Vec3): Double = generateSequence(2 * (landing.major + landing.minor)) { length ->
            (from + way * length).let { length - landing.signedDistance(it) / (landing.gradient(it) dot way) }
        }.zipWithNext().first { (length, nearer) -> !(nearer < length) }.first
    }
}
