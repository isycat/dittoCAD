package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

internal class ConeRoot(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val points = listOf(edge.startVertex, edge.endVertex)
    private val start = points.first().position
    private val run = points.last().position - start
    private val axis = run.normalized()
    private val epsilon = tolerance.over(body).linear

    private class End(val rim: Edge, val side: Edge, val stop: Vertex, val cap: Face, val wall: Face, val slope: Double)

    private class Groove(val flat: Face, val root: Face, val centre: Vec3, val ends: List<End>, val opposite: Edge)

    private fun incident(face: Face, v: Vertex): Edge? =
        face.edges.singleOrNull { it !== edge && (it.startVertex === v || it.endVertex === v) }

    private fun end(flat: Face, root: Face, point: Vertex): End? {
        val rim = incident(root, point) ?: return null
        val side = incident(flat, point) ?: return null
        val cap = body.facesOn(rim).singleOrNull { it !== root }
        val wall = body.facesOn(side).singleOrNull { it !== flat }
        return if (cap != null && wall != null) limit(rim, side, cap, wall, point) else null
    }

    private fun limit(rim: Edge, side: Edge, cap: Face, wall: Face, point: Vertex): End? {
        val circle = rim.curve as? Circle ?: return null
        val cone = wall.surface as? Cone ?: return null
        val direction = if (point === points.first()) axis else -axis
        val slope = (cone.frame.z dot direction) * cone.slope
        val apart = cone.frame.origin - circle.frame.origin
        val coaxial = (axis cross cone.frame.z).length <= tolerance.angular && (axis cross apart).length <= epsilon
        val square = cap.surface is Plane && (cap.normalAt(point.position) + direction).length <= tolerance.angular
        val stop = if (rim.startVertex === point) rim.endVertex else rim.startVertex
        val sits = abs(cone.signedDistance(stop.position)) <= epsilon && rim.end - rim.start < PI && wall.loops.size == 1
        return End(rim, side, stop, cap, wall, slope).takeIf { wall.forward && slope > tolerance.angular && coaxial && square && sits }
    }

    private fun groove(): Groove? {
        val faces = body.facesOn(edge)
        val root = faces.singleOrNull { it.forward && it.surface is Cylinder }
        val flat = faces.singleOrNull { it.surface is Plane }
        return if (root != null && flat != null) groove(root, flat) else null
    }

    private fun groove(root: Face, flat: Face): Groove? {
        if (listOf(root, flat).any { it.edges.size != 2 * points.size || it.loops.size != 1 }) return null
        val shape = root.surface as Cylinder
        val centre = shape.frame.origin + axis * ((start - shape.frame.origin) dot axis)
        val ends = points.mapNotNull { end(flat, root, it) }
        val stops = ends.map(End::stop)
        if (stops.size != points.size) return null
        val opposite = root.edges.singleOrNull { it.curve is Line && it.startVertex in stops && it.endVertex in stops }
        val straight = (shape.frame.z cross axis).length <= tolerance.angular
        val parallel = (stops.first().position + run).distanceTo(stops.last().position) <= epsilon
        val same = ends.zip(points).all { (end, point) ->
            val circle = end.rim.curve as Circle
            val offset = point.position - start
            circle.frame.origin.distanceTo(centre + offset) <= epsilon && abs(circle.radius - shape.radius) <= epsilon
        }
        return opposite?.let { Groove(flat, root, centre, ends, it) }?.takeIf { straight && parallel && same }
    }

    private class Profile(val centre: Vec3, val contact: Vec3, val middle: Vec3)

    // Each possible centre over the short arc falls short of a full radius from the plane.
    private fun past(g: Groove, n: Vec3): Boolean {
        val rim = g.ends.first().rim
        val stations = listOf(rim.start, rim.end) + rim.extremes(n)
        return stations.all {
            val p = rim.curve.point(it)
            val centre = p + (p - g.centre).normalized() * radius
            ((centre - start) dot n) < radius - epsilon
        }
    }

    private fun profile(g: Groove): Profile? {
        val n = g.flat.normalAt(start)
        val stop = g.ends.first().stop.position
        val delta = stop - start
        val h = delta dot n
        if (h <= epsilon || h >= radius - epsilon || !past(g, n)) return null
        val side = (axis cross n).normalized()
        val out = if (((start - g.centre) dot side) > 0) side else -side
        val t = (delta dot out) + sqrt(h * (2 * radius - h))
        if (t <= epsilon) return null
        val at = start + out * t
        val centre = at + n * radius
        val middle = centre + ((at - centre) + (stop - centre)).normalized() * radius
        val turn = along(Circle(Frame.fromZ(centre, axis), radius), Vertex(at), Vertex(stop), middle)
        val clearance = turn.extremes((centre - g.centre).normalized())
        val valid = clearance.all { turn.curve.point(it).distanceTo(g.centre) > start.distanceTo(g.centre) + epsilon }
        return Profile(centre, at, middle).takeIf { valid }
    }

    private fun control(o: Vec3, p: Vec3, q: Vec3): Vec3 {
        val u = p - o
        val v = q - o
        return o + (u + v) * ((u dot u) / ((u dot u) + (u dot v)))
    }

    private fun clear(g: Groove, profile: Profile): Boolean {
        val stop = g.ends.first().stop.position
        val at = profile.contact
        val hullPoints = listOf(start, stop, at, control(g.centre, start, stop), control(profile.centre, at, stop))
        val max = hullPoints.maxOf { it.distanceTo(g.centre) } - start.distanceTo(g.centre)
        if (g.ends.sumOf { max / it.slope } + epsilon >= run.length) return false
        val hull = hullPoints + hullPoints.map { it + run }
        val local = g.ends.flatMap { listOf(it.cap, it.wall) } + listOf(g.flat, g.root)
        val axes = hullPoints.map { (axis cross (it - g.centre)).normalized() } + axis + g.flat.normalAt(start)
        return meeting(Aabb.of(hull), epsilon).all { face ->
            face in local || axes.any { direction ->
                val bound = face.spanAlong(direction)
                val from = bound?.start ?: -face.extent.reachAlong(Vec3.ZERO, -direction)
                val to = bound?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, direction)
                hull.all { (it dot direction) <= from + epsilon } || hull.all { (it dot direction) >= to - epsilon }
            }
        }
    }

    private class Contact(val at: Vertex, val rail: Edge, val arc: Edge)

    private fun contact(g: Groove, profile: Profile, band: Cylinder, i: Int): Contact? {
        val end = g.ends[i]
        val axial = if (i == 0) axis else -axis
        val offset = points[i].position - start
        fun raised(p: Vec3) = p + offset + axial * ((p.distanceTo(g.centre) - start.distanceTo(g.centre)) / end.slope)

        val at = Vertex(raised(profile.contact))
        val mid = raised(profile.middle)
        val side = end.side
        val t = side.curve.parameter(at.position)

        if (t <= side.start || t >= side.end || side.curve.point(t).distanceTo(at.position) > epsilon) return null
        val rail = if (side.startVertex === points[i]) {
            Edge(side.curve, t, side.end, at, side.endVertex)
        } else {
            Edge(side.curve, side.start, t, side.startVertex, at)
        }
        val through = listOf(at.position, end.stop.position)
        val cut = sectionNear(band, end.wall.surface, mid, radius, tolerance, through)
        val arc = along(cut, at, end.stop, mid)

        return Contact(at, rail, arc).takeIf { arc.distanceTo(mid) <= epsilon }
    }

    private fun patch(face: Face, edges: List<Edge>): Face = face.withLoops(listOf(closedLoop(edges, face.surface, face.forward)))

    // Each original cap arc now bounds the longer conical flank instead of the short cylindrical strip.
    private fun joined(g: Groove, profile: Profile, label: String): Body? {
        val band = Cylinder(Frame.fromZ(profile.centre, axis), radius)
        val ends = g.ends.indices.mapNotNull { contact(g, profile, band, it) }
        if (ends.size != g.ends.size) return null
        val line = segment(ends.first().at, ends.last().at)
        val arcs = listOf(line, g.opposite) + ends.map(Contact::arc)
        val made = Face(band, false, listOf(closedLoop(arcs, band, false)), FaceName(label))
        val moved = g.ends.map(End::side) + edge
        val kept = g.flat.edges.filterNot { it in moved }
        val flank = patch(g.flat, kept + line + ends.map(Contact::rail))
        val caps = g.ends.zip(ends) { end, meet ->
            val border = end.wall.edges.filterNot { it === end.side } + listOf(meet.rail, meet.arc, end.rim)
            end.wall to listOf(patch(end.wall, border))
        }.toMap()
        val edited = caps + (g.root to emptyList()) + (g.flat to listOf(flank))
        val result = carriedBody(body, edited, listOf(made))
        val sound = BodyCheck.soundSince(result, listOf(body), tolerance)

        return result.takeIf { sound }
    }

    fun made(name: String): Body? = outcomeOf {
        val g = groove() ?: return@outcomeOf null
        val label = listOf(g.flat, g.root).map { it.name.value }.sorted().joinToString("|", "$name[", "]")

        val profile = profile(g) ?: return@outcomeOf null

        if (clear(g, profile)) joined(g, profile, label) else null
    }.orNull()
}
