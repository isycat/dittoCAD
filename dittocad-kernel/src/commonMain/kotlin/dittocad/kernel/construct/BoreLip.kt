package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PlanarPath
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class BoreLip(private val boundary: BoreBoundary, val slot: Face, private val bore: Face) {
    private val row = boundary.row
    private val fit = row.fit
    private val size = row.size
    private val shelf = boundary.shelf
    private val tube = bore.surface as Cylinder
    private val mouth = slot.edges.singleOrNull { shelf in row.body.facesOn(it) } ?: row.missed(slot)
    private val rail = slot.edges.singleOrNull { bore in row.body.facesOn(it) } ?: row.missed(slot)
    private val normal = shelf.normalAt(mouth.midpoint)
    val ring = slot.surface as? Torus ?: row.missed(slot)
    val boreRadius = tube.radius
    val plane = ring.frame.origin + normal * ring.minor
    val major = boreRadius + size
    private val x = (mouth.midpoint - plane).normalized()
    private val y = normal cross x
    private val center = plane - normal * size
    private val proposed = Torus(Frame(center, x, y), major, size, 0.0)
    private val parts = mutableListOf<Face>()

    private fun radial(a: Double) = x * cos(a) + y * sin(a)

    private fun angle(p: Vec3) = atan2((p - plane) dot y, (p - plane) dot x)

    private inner class Side(val down: Coedge) {
        val top = down.startVertex
        val low = down.endVertex
        val begin = angle(top.position)
        val end = angle(low.position)
    }

    private fun patch(surface: Surface, left: Side, right: Side, top: Edge, low: Edge) {
        val around = listOf(Coedge(top, true), right.down, Coedge(low, false), Coedge(left.down.edge, !left.down.forward))
        parts += Face(surface, true, listOf(Loop(around)), row.name(slot, parts.size), slot.origins)
        boundary.keep(bore, low)
    }

    private fun seam(edge: Edge, across: Face): Edge {
        val other = across.surface as? Torus ?: row.missed(across)
        val top = listOf(edge.startVertex, edge.endVertex).singleOrNull { mouth.endsAt(it) } ?: row.missed(slot)
        val low = if (edge.startVertex === top) edge.endVertex else edge.startVertex
        val upright = bore.edges.singleOrNull { it !== rail && it.endsAt(low) } ?: row.missed(bore)
        val arm = other.frame.origin - ring.frame.origin
        if (upright.curve !is Line || !rail.endsAt(low) || abs(arm dot normal) > fit.linear) row.missed(slot)
        if (arm.length <= fit.linear || arm.length >= 2 * boreRadius - fit.linear) row.missed(across)
        fun track(at: Vec3) = PlanarPath.Round(Circle(Frame(at, x, y), major), -1.0)

        val curve = MitreSeam(track(center), track(center + arm), proposed.frame, size, top.position)
        val last = Vertex(curve.point(0.0))
        boundary.shorten(upright, low, last)
        return Edge(curve, 0.0, PI / 2, last, Vertex(curve.point(PI / 2)))
    }

    private fun section(a: Double, depth: Double = size, lean: Double = 0.0): Side {
        val u = radial(a)
        val at = plane - normal * depth
        val circle = Circle(Frame(at + u * major, normal, -u), size)
        val edge = Edge(circle, lean, PI / 2, Vertex(circle.point(lean)), Vertex(at + u * boreRadius))
        return Side(Coedge(edge, true))
    }

    private fun turn(left: Side, right: Side) {
        if (right.begin - left.begin <= fit.angular || right.end - left.end <= fit.angular) row.missed(slot)
        val land = Edge(Circle(Frame(plane, x, y), major), left.begin, right.begin, left.top, right.top)
        val foot = Edge(Circle(proposed.frame, boreRadius), left.end, right.end, left.low, right.low)
        boundary.lip(land)
        patch(proposed, left, right, land, foot)
    }

    // A speed of at least major and an upper bound on the centre's second derivative bound the pipe curvature.
    private fun regular(limit: Double, reach: Double): Boolean {
        val excess = major - limit
        if (excess <= fit.linear || excess >= reach - fit.linear || limit <= ring.major) return false
        val rise = sqrt(reach * reach - excess * excess)
        val slopeSquared = major * major - limit * limit
        val bend = slopeSquared * reach * reach / (rise * rise * rise) + excess * major / rise
        return size * sqrt(major * major + bend * bend) < major * major
    }

    // The rolling centre stays on the bore offset and rises exactly as far as the cove offset requires.
    private fun wing(left: Side, right: Side, face: Face, base: Double) {
        val side = face.surface as? Cylinder ?: row.missed(face)
        val limit = (side.frame.origin - plane) dot radial(base)
        val reach = side.radius + size
        if (face.forward || !regular(limit, reach)) row.missed(face)
        if (abs(((side.frame.origin - plane) dot normal) - side.radius) > fit.linear) row.missed(face)
        if (abs(side.frame.z dot normal) > fit.angular || abs(side.frame.z dot radial(base)) > fit.angular) row.missed(face)
        val ridge = Cylinder(Frame(plane, x, y), major)
        val fence = Cylinder(side.frame, reach)
        val trace = Meeting(ridge, fence).trace(left.end..right.end, false) { t ->
            val excess = major * cos(t - base) - limit
            plane + radial(t) * major - normal * (sqrt(reach * reach - excess * excess) - side.radius)
        }
        sweep(left, right, face, IntersectionCurve(ridge, fence, trace))
    }

    private fun sweep(left: Side, right: Side, face: Face, path: IntersectionCurve) {
        val side = face.surface
        val start = path.knots.first()
        val stop = path.knots.last()
        val edge = Edge(ContactCurve(path, side), start, stop, left.top, right.top)
        val ground = Edge(ContactCurve(path, tube), start, stop, left.low, right.low)
        boundary.keep(face, edge)
        patch(Pipe(path, size, tube, -PI), left, right, edge, ground)
    }

    private fun concentric(elbow: Face, left: Side, right: Side, depth: Double) {
        val z = plane - normal * depth
        val h = left.top.position
        val height = plane + normal * ((h - plane) dot normal)
        val tip = h.distanceTo(height)
        val lip = Edge(Circle(Frame(height, x, y), tip), left.begin, right.begin, left.top, right.top)
        val foot = Edge(Circle(Frame(z, x, y), boreRadius), left.end, right.end, left.low, right.low)
        boundary.keep(elbow, lip)
        patch(Torus(Frame(z, x, y), major, size, 0.0), left, right, lip, foot)
    }

    private fun rounded(ends: List<Side>, edge: Edge, close: List<Edge>) {
        val elbow = row.beside(shelf, edge)
        val corner = elbow.surface as? Torus ?: row.missed(elbow)
        val excess = major - corner.major
        val sum = size + corner.minor
        if (elbow.forward || (corner.frame.z cross normal).length > fit.angular) row.missed(elbow)
        if ((corner.frame.origin - plane - normal * corner.minor).length > fit.linear) row.missed(elbow)
        if (!regular(corner.major, sum)) row.missed(elbow)
        val depth = sqrt(sum * sum - excess * excess) - corner.minor
        val lean = asin(excess / sum)
        val outer = acos(corner.major / major)
        val points = listOf(edge.startVertex, edge.endVertex).sortedBy { angle(it.position) }
        val span = angle(points.last().position) - angle(points.first().position)
        if (abs(span - (edge.end - edge.start)) * corner.major > fit.linear) row.missed(elbow)
        val touched = mutableSetOf(edge)
        boundary.remove(edge)
        val joins = points.mapIndexed { i, point ->
            val meridian = elbow.edges.singleOrNull { it !== edge && it.endsAt(point) } ?: row.missed(elbow)
            val wall = row.beside(elbow, meridian)
            val straight = wall.edges.singleOrNull { it !== meridian && it.endsAt(point) } ?: row.missed(wall)
            touched += straight
            val alpha = angle(point.position)
            val cut = section(alpha, depth, lean)
            val stop = section(alpha + if (i == 0) -outer else outer)
            if (i == 0) {
                turn(ends.first(), stop)
                wing(stop, cut, wall, alpha)
            } else {
                turn(stop, ends.last())
                wing(cut, stop, wall, alpha)
            }
            boundary.consumed(straight, point, stop.top)
            boundary.shorten(meridian, point, cut.top)
            cut
        }
        if (touched != close.toSet()) row.missed(shelf)
        concentric(elbow, joins.first(), joins.last(), depth)
    }

    private fun straight(ends: List<Side>, wall: Edge) {
        if (wall.curve !is Line) row.missed(shelf)
        val foot = wall.curve.point(wall.parameterOf(plane))
        val limit = foot.distanceTo(plane)
        if (limit <= ring.major || limit >= major - fit.linear) row.missed(shelf)
        val base = angle(foot)
        val alpha = acos(limit / major)
        if (base + alpha <= ends.first().begin || base - alpha >= ends.last().begin) {
            turn(ends.first(), ends.last())
        } else {
            val left = section(base - alpha)
            val right = section(base + alpha)
            turn(ends.first(), left)
            turn(right, ends.last())
            boundary.consumed(wall, left.top, right.top)
            wing(left, right, row.beside(shelf, wall), base)
        }
    }

    private fun boreDepth() {
        aligned()
        if (!mouth.isClosed || !rail.isClosed || slot.edges.size != 2) row.missed(slot)
        val root = rail.curve as Circle
        if ((root.frame.origin - ring.frame.origin).length > fit.linear || abs(root.radius - boreRadius) > fit.linear) row.missed(slot)
        val far = bore.edges.singleOrNull { it !== rail } ?: row.missed(bore)
        val end = far.curve as? Circle ?: row.missed(bore)
        if (!far.isClosed || (end.frame.z cross normal).length > fit.angular) row.missed(bore)
        if (((plane - end.frame.origin) dot normal) <= size + fit.linear) row.missed(bore)
    }

    private fun crossing(stop: Face, edge: Edge): CrossingCove {
        val cove = stop.surface as? Torus ?: row.missed(stop)
        val circle = edge.curve as? Circle ?: row.missed(stop)
        if (stop.forward || (cove.frame.z cross normal).length > fit.angular) row.missed(stop)
        if ((cove.frame.origin - circle.frame.origin - normal * cove.minor).length > fit.linear) row.missed(stop)
        if (abs(cove.major - circle.radius) > fit.linear) row.missed(stop)
        return CrossingCove(Cylinder(Frame(plane, x, y), major), cove, size)
    }

    fun around(): List<Face> {
        boreDepth()
        val edge = boundary.contacts(this).singleOrNull() ?: row.missed(shelf)
        val stop = row.beside(shelf, edge)
        val crossing = crossing(stop, edge)
        val span = crossing.interval(ring.major, fit.linear) ?: row.missed(stop)
        val local = setOf(bore, shelf, slot, stop)
        if (row.body.facesMeeting(crossing.bounds(), fit.linear).any { it !in local }) row.missed(slot)
        val a = span.start
        val b = span.endInclusive
        val left = section(a)
        val right = section(b)
        val land = Edge(Circle(Frame(plane, x, y), major), b, a + 2 * PI, right.top, left.top)
        val foot = Edge(Circle(proposed.frame, boreRadius), b, a + 2 * PI, right.low, left.low)
        boundary.lip(land)
        boundary.split(edge, left.top, right.top)
        boundary.startOnBore(foot)
        patch(proposed, right, left, land, foot)
        sweep(left, right, stop, crossing.path(span))
        return parts
    }

    private fun aligned() {
        val square = (ring.frame.z cross normal).length <= fit.angular && (tube.frame.z cross normal).length <= fit.angular
        val aligned = ((plane - tube.frame.origin) cross normal).length <= fit.linear
        if (!slot.forward || !square || !aligned) row.missed(slot)
        if (abs(boreRadius + ring.minor - ring.major) > fit.linear) row.missed(slot)
        if (mouth.curve !is Circle || rail.curve !is Circle) row.missed(slot)
        if (abs((mouth.midpoint - plane) dot normal) > fit.linear) row.missed(slot)
    }

    private fun ends(): List<Side> {
        aligned()
        val cuts = slot.edges.filterNot { it === mouth || it === rail }
        if (cuts.size != 2) row.missed(slot)
        return cuts.map { edge -> Side(Coedge(boundary.seam(slot, edge) { seam(edge, it) }, false)) }.sortedBy { it.begin }
    }

    fun rolled(): List<Face> {
        val ends = ends()
        val close = boundary.contacts(this)
        val corner = close.singleOrNull {
            val curve = it.curve as? Circle
            curve != null && curve.frame.origin.distanceTo(plane) < fit.linear && curve.radius > ring.major
        }
        when {
            close.isEmpty() -> turn(ends.first(), ends.last())
            corner != null -> rounded(ends, corner, close)
            else -> straight(ends, close.singleOrNull() ?: row.missed(shelf))
        }
        return parts
    }
}
