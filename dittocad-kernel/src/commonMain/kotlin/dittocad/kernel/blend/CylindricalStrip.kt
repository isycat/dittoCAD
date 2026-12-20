package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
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
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// When a fillet fills the short arc between two teeth it runs through its far end and stays tangent to the first tooth.
internal class CylindricalStrip(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val ends = listOf(edge.startVertex, edge.endVertex)
    private val pole = ends.first().position
    private val reach = ends.last().position - pole
    private val axis = reach.normalized()
    private val epsilon = tolerance.linear

    private class Wall(val face: Face, val centre: Vec3, val radius: Double, val arcs: List<Edge>, val far: List<Vertex>, val seam: Edge)

    private fun wall(face: Face): Wall? {
        val surface = face.surface as? Cylinder ?: return null
        val straight = (surface.frame.z cross axis).length <= tolerance.angular && face.loops.size == 1
        if (!straight || face.edges.size != 2 * ends.size) return null
        val arcs = boundaries(face) ?: return null
        val far = arcs.zip(ends) { arc, at -> if (arc.startVertex === at) arc.endVertex else arc.startVertex }
        val seam = face.edges.singleOrNull { it !== edge && it.curve is Line && it.startVertex in far && it.endVertex in far }
        val parallel = (far.first().position + reach).distanceTo(far.last().position) <= epsilon
        val centre = surface.frame.origin + axis * ((pole - surface.frame.origin) dot axis)
        return seam?.let { Wall(face, centre, surface.radius, arcs, far, it) }?.takeIf { parallel && square(it) }
    }

    private fun boundaries(face: Face): List<Edge>? {
        val arcs = ends.mapNotNull { at ->
            face.edges.singleOrNull { it.curve is Circle && (it.startVertex === at || it.endVertex === at) }
        }
        return arcs.takeIf { it.size == ends.size && arcs.all { arc -> arc.end - arc.start < PI } }
    }

    private fun square(wall: Wall): Boolean = wall.arcs.zip(ends).all { (arc, end) ->
        val circle = arc.curve as Circle
        val offset = axis * ((end.position - pole) dot axis)
        val aligned = (circle.frame.z cross axis).length <= tolerance.angular
        val same = abs(circle.radius - wall.radius) <= epsilon && circle.frame.origin.distanceTo(wall.centre + offset) <= epsilon
        aligned && same
    }

    private fun caps(a: Wall, b: Wall): List<Face>? {
        val walls = ends.indices.mapNotNull { i ->
            body.facesOn(a.arcs[i]).singleOrNull { it !== a.face && it in body.facesOn(b.arcs[i]) }
        }
        return walls.takeIf {
            it.distinct().size == ends.size && it.all { cap ->
                cap.surface is Plane && (cap.normalAt(pole) cross axis).length <= tolerance.angular
            }
        }
    }

    // The centres tangent to the whole short arc lie too close to the tooth.
    private fun beyond(a: Wall, b: Wall): Boolean {
        val arc = b.arcs.first()
        val towards = a.centre - b.centre
        val stations = listOf(arc.start, arc.end) + arc.extremes(towards.normalized())
        return radius < b.radius && stations.all { t ->
            val start = arc.curve.point(t)
            val centre = start + (b.centre - start) * (radius / b.radius)
            centre.distanceTo(a.centre) < a.radius + radius - epsilon
        }
    }

    private fun centres(a: Wall, stop: Vec3): List<Vec3> {
        val apart = stop - a.centre
        val d = apart.length
        if (d <= a.radius + epsilon || d >= a.radius + 2 * radius - epsilon) return emptyList()
        val line = apart / d
        val depth = (d + a.radius * (a.radius + 2 * radius) / d) / 2
        val across = (axis cross line) * sqrt((a.radius + radius - depth) * (a.radius + radius + depth))
        val middle = a.centre + line * depth
        return listOf(middle + across, middle - across)
    }

    private class Blend(val centre: Vec3, val feet: List<Vertex>, val arcs: List<Edge>)

    private fun candidate(a: Wall, b: Wall, centre: Vec3): Blend? {
        val foot = a.centre + (centre - a.centre) * (a.radius / (a.radius + radius))
        val feet = listOf(Vertex(foot), Vertex(foot + reach))
        val on = feet.indices.all { i ->
            val q = feet[i].position
            a.arcs[i].distanceTo(q) <= epsilon && q.distanceTo(ends[i].position) > epsilon && q.distanceTo(a.far[i].position) > epsilon
        }
        if (!on || foot.distanceTo(b.centre) >= b.radius - epsilon) return null
        val arcs = feet.zip(b.far) { at, stop ->
            val circle = Circle(Frame.fromZ(centre + axis * ((at.position - pole) dot axis), axis), radius)
            along(circle, at, stop, (at.position + stop.position) / 2.0)
        }
        val first = arcs.first()
        val direction = (centre - b.centre).normalized()
        val inside = first.extremes(direction).all { first.curve.point(it).distanceTo(b.centre) < b.radius - epsilon }
        return Blend(centre, feet, arcs).takeIf { inside && first.end - first.start < PI }
    }

    private fun profile(a: Wall, b: Wall): Blend? {
        val tip = b.far.first().position
        fun along(wall: Wall): Vec3 {
            val arc = wall.arcs.first()
            val tangent = if (arc.startVertex === ends.first()) arc.curve.derivative(arc.start) else -arc.curve.derivative(arc.end)
            return tangent.normalized()
        }

        val outside = (along(b) dot (pole - a.centre)) > epsilon && (along(a) dot (b.centre - pole)) > epsilon
        if (!outside || a.centre.distanceTo(b.centre) <= epsilon || !beyond(a, b)) return null
        return centres(a, tip).mapNotNull { candidate(a, b, it) }.singleOrNull()
    }

    private fun control(centre: Vec3, first: Vec3, last: Vec3): Vec3 {
        val x = first - centre
        val y = last - centre
        return centre + (x + y) * ((x dot x) / ((x dot x) + (x dot y)))
    }

    private fun clear(a: Wall, b: Wall, blend: Blend, caps: List<Face>): Boolean {
        val stop = b.far.first().position
        val foot = blend.feet.first().position
        val hull = listOf(
            pole,
            stop,
            foot,
            control(a.centre, pole, foot),
            control(b.centre, pole, stop),
            control(blend.centre, foot, stop),
        )
        val prism = hull + hull.map { it + reach }
        val local = caps + listOf(a.face, b.face)
        val directions = hull.flatMapIndexed { i, p ->
            hull.drop(i + 1).mapNotNull { q -> ((p - q) cross axis).takeIf { it.length > epsilon }?.normalized() }
        } + axis
        val neighbour = body.facesOn(b.seam).singleOrNull { it !== b.face } ?: return false
        return meeting(Aabb.of(prism), epsilon).all { face ->
            val next = face === neighbour
            val normals = if (next) listOf(face.normalAt(stop)) + directions else directions
            face in local || apart(face, prism, normals, if (next) epsilon else -epsilon)
        }
    }

    private fun apart(face: Face, prism: List<Vec3>, normals: List<Vec3>, margin: Double): Boolean {
        val surface = face.surface
        // Inside a convex cylinder or cone the whole hull stays clear of the surface.
        if ((surface is Cone || surface is Cylinder) && prism.all { surface.signedDistance(it) < -epsilon }) return true
        return normals.any { normal ->
            val span = face.spanAlong(normal)
            val from = span?.start ?: -face.extent.reachAlong(Vec3.ZERO, -normal)
            val to = span?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, normal)
            prism.all { (it dot normal) <= from + margin } || prism.all { (it dot normal) >= to - margin }
        }
    }

    private fun shortened(arc: Edge, foot: Vertex, at: Vertex): Coedge {
        val t = wrapped(arc.curve.parameter(foot.position), arc.start, TWO_PI)
        val kept = if (arc.startVertex === at) {
            Edge(arc.curve, t, arc.end, foot, arc.endVertex)
        } else {
            Edge(arc.curve, arc.start, t, arc.startVertex, foot)
        }
        return Coedge(kept, true)
    }

    private fun changed(face: Face, edits: Map<Edge, Coedge>): Face = face.withLoops(
        face.loops.map { loop ->
            Loop(
                loop.coedges.map { old ->
                    edits[old.edge]?.let { if (old.forward) it else it.reversed() } ?: old
                },
            )
        },
    )

    private fun joined(a: Wall, b: Wall, blend: Blend, caps: List<Face>, name: String): Body? {
        val edits = ends.indices.flatMap { i ->
            val cut = blend.arcs[i]
            val forward = (b.arcs[i].startVertex === ends[i]) == (cut.startVertex === blend.feet[i])
            listOf(a.arcs[i] to shortened(a.arcs[i], blend.feet[i], ends[i]), b.arcs[i] to Coedge(cut, forward))
        }.toMap() + (edge to Coedge(segment(blend.feet.first(), blend.feet.last()), true))
        val label = listOf(a.face, b.face).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val fillet = Face(Cylinder(Frame.fromZ(blend.centre, axis), radius), false, changed(b.face, edits).loops, FaceName(label))
        val local = (caps + a.face).associateWith { listOf(changed(it, edits)) } + (b.face to emptyList())
        val made = carriedBody(body, local, listOf(fillet))
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun made(a: Wall, b: Wall, name: String): Body? {
        val caps = caps(a, b) ?: return null
        val profile = profile(a, b) ?: return null
        return if (clear(a, b, profile, caps)) joined(a, b, profile, caps, name) else null
    }

    fun made(name: String): Body? = outcomeOf {
        val faces = body.facesOn(edge)
        val a = faces.singleOrNull { it.forward }?.let(::wall)
        val b = faces.singleOrNull { !it.forward }?.let(::wall)
        if (a == null || b == null) null else made(a, b, name)
    }.orNull()
}
