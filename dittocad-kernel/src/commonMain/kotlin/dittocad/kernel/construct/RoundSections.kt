package dittocad.kernel.construct

import dittocad.kernel.blend.nearCrossing
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

// Two rounds on one plane share a section where the opposite supports meet on a smooth rim.
internal class RoundSections(
    private val body: Body,
    private val rounds: Map<FaceName, Round>,
    private val size: Double,
    private val tolerance: Tolerance,
) {
    class Section(val edge: Edge, val circle: Circle, val feet: Map<Vertex, Vec3>, val border: Pair<Edge, BSplineCurve>? = null)

    class Index(val curves: Map<Edge, Curve>, val feet: Map<Vertex, Vec3>) {
        constructor(sections: List<Section>) : this(
            sections.associate { it.edge to it.circle } + sections.mapNotNull { it.border },
            sections.flatMap { it.feet.entries }.associate { it.key to it.value },
        )

        operator fun plus(other: Index) = Index(curves + other.curves, feet + other.feet)
    }

    private class Joint(val edge: Edge, val pair: List<Face>, val wall: Plane, val other: List<Face>, val ends: Ends)

    private class Ends(val foot: Vertex, val toe: Vertex, val seam: Edge)

    private val joints by lazy { joints() }

    private fun joints() = rounds.keys.flatMap { name ->
        body.faceCalled(name)?.edges.orEmpty().filter { it.curve is Circle }
    }.distinct().mapNotNull(::shared)

    private fun shared(edge: Edge): Joint? {
        val (a, b) = body.facesOn(edge).distinct().takeIf { it.size == 2 } ?: return null
        val left = rounds[a.name]?.walls() ?: return null
        val right = rounds[b.name]?.walls() ?: return null
        val common = left.intersect(right).singleOrNull() ?: return null
        val wall = body.faceCalled(common) ?: return null
        val other = listOf(left, right).map { names ->
            (names - common).singleOrNull()?.let(body::faceCalled) ?: return null
        }
        val plane = wall.surface as? Plane ?: return null
        return ends(edge, wall, other)?.let { Joint(edge, listOf(a, b), plane, other, it) }
    }

    fun placed(on: (Face) -> Surface): List<Section> = joints.mapNotNull { joint ->
        val section = junction(joint) ?: return@mapNotNull null
        section.takeIf { joint.pair.all { fits(on(it), section) } }
    }

    fun continued(): Body {
        val changes = joints.mapNotNull(::continued).groupBy({ it.first }, { it.second })
        val replaced = changes.mapNotNull { (face, surfaces) ->
            val surface = surfaces.distinct().singleOrNull() ?: return@mapNotNull null
            face to listOf(Face(surface, face.forward, face.loops, face.name, face.origins))
        }.toMap()
        return if (replaced.isEmpty()) body else carriedBody(body, replaced, emptyList())
    }

    private fun continued(joint: Joint): Pair<Face, BSplineSurface>? {
        val other = joint.other
        if (other.any { it.surface !is BSplineSurface || it.name in rounds }) return null
        val contact = circular(joint) ?: return null
        return other.firstNotNullOfOrNull { face ->
            val short = face.surface as BSplineSurface
            val neighbour = other.single { it !== face }.surface as BSplineSurface
            short.continuedAlong(neighbour, contact.onRim, tolerance)?.let { face to it }
        }
    }

    private fun fits(surface: Surface, section: Section): Boolean {
        if (surface is Cylinder && section.border != null) {
            val axis = surface.frame.z
            val offset = section.circle.frame.origin - surface.frame.origin
            return abs(surface.radius - size) <= tolerance.linear && (offset cross axis).length <= tolerance.linear &&
                (axis cross section.circle.frame.z).length <= tolerance.angular &&
                section.feet.values.all { abs(surface.signedDistance(it)) <= tolerance.linear }
        }
        if (surface !is Pipe || surface.varies || abs(surface.radius - size) > tolerance.linear) return false
        val centre = section.circle.frame.origin
        val path = surface.spine
        return path.point(path.parameter(centre)).distanceTo(centre) <= tolerance.linear &&
            section.feet.values.all { abs(surface.signedDistance(it)) <= tolerance.linear }
    }

    private fun Round.walls(): Set<FaceName> = (sides.first + sides.second).toSet()

    private fun ends(edge: Edge, wall: Face, other: List<Face>): Ends? {
        val ends = listOf(edge.startVertex, edge.endVertex)
        val v = ends.singleOrNull { body.facesAt.getValue(it).containsAll(other) } ?: return null
        val w = ends.singleOrNull { it !== v && wall in body.facesAt.getValue(it) } ?: return null
        return body.edgesEnding(v).singleOrNull { body.facesOn(it).containsAll(other) }
            ?.takeIf { smoothAlong(it, other.first(), other.last(), tolerance) }?.let { Ends(v, w, it) }
    }

    private fun circular(joint: Joint): RimSection.Contact? {
        val rim = joint.ends.seam.curve as? Circle ?: return null
        return RimSection(rim, joint.wall, joint.edge.curve as Circle, tolerance).at(joint.ends.foot.position, size)
    }

    private fun junction(joint: Joint): Section? {
        val ends = joint.ends
        if (ends.seam.curve is BSplineCurve) return onBorder(joint)
        return circular(joint)?.takeIf { contact ->
            joint.other.all { abs(it.surface.signedDistance(contact.onRim)) <= tolerance.linear }
        }?.let { Section(joint.edge, it.circle, mapOf(ends.foot to it.onRim, ends.toe to it.onPlane)) }
    }

    private fun onBorder(joint: Joint): Section? {
        val spline = joint.other.mapNotNull { it.surface as? BSplineSurface }.singleOrNull() ?: return null
        val flank = joint.other.mapNotNull { it.surface as? Plane }.singleOrNull() ?: return null
        val border = TangentBorder(joint.wall, flank, joint.edge.curve as Circle, tolerance)
        val ends = joint.ends
        return border.on(spline, ends.seam)?.let { side ->
            border.at(side, ends.foot.position, ends.toe.position, size)?.let { contact ->
                val feet = mapOf(ends.foot to contact.onRim, ends.toe to contact.onPlane)
                Section(joint.edge, contact.circle, feet, ends.seam to side)
            }
        }
    }
}

internal class RimSection(private val rim: Circle, private val plane: Plane, private val old: Circle, private val tolerance: Tolerance) {
    class Contact(val circle: Circle, val onRim: Vec3, val onPlane: Vec3)

    fun at(foot: Vec3, size: Double): Contact? {
        val from = old.frame.origin
        val gap = plane.signedDistance(from)
        val fits = abs(abs(gap) - old.radius) <= tolerance.linear && abs(foot.distanceTo(from) - old.radius) <= tolerance.linear &&
            rim.point(rim.parameter(foot)).distanceTo(foot) <= tolerance.linear
        if (!fits || size <= tolerance.linear) return null
        return contact(foot, size, if (gap > 0.0) size else -size)
    }

    private fun contact(foot: Vec3, size: Double, distance: Double): Contact? {
        val path = centres(foot, size) ?: return null
        val centre = path.nearCrossing(plane, plane.frame.z, distance, old.frame.origin, tolerance) ?: return null
        val p = rim.point(rim.parameter(centre))
        val q = centre - plane.frame.z * distance
        val axis = ((p - centre) cross (q - centre)).takeIf { it.length > tolerance.angular * size * size }?.normalized() ?: return null
        val direction = if ((axis dot old.frame.z) > 0.0) axis else -axis
        return Contact(Circle(Frame.fromZ(centre, direction), size), p, q)
    }

    // The radial component changes the circle's radius and the axial component shifts its plane.
    private fun centres(foot: Vec3, size: Double): Circle? {
        val radial = (foot - rim.frame.origin).normalized()
        val offset = old.frame.origin - foot
        if (abs(offset dot (rim.frame.z cross radial)) > tolerance.linear || offset.length <= tolerance.linear) return null
        val scaled = offset.normalized() * size
        val shift = rim.frame.z * (scaled dot rim.frame.z)
        val radius = rim.radius + (scaled dot radial)
        if (radius <= tolerance.linear) return null
        return Circle(rim.frame.copy(origin = rim.frame.origin + shift), radius)
    }
}
