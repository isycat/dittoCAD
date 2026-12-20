package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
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
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// At the corner of a raised rib, a contact that runs out of wall rests on its far edge.
internal class RibCorner(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val ends = listOf(edge.startVertex, edge.endVertex)
    private val point = ends.first().position
    private val axis = (ends.last().position - point).normalized()

    private class Wall(val face: Face, val rims: List<Edge>, val rail: Edge, val far: List<Vertex>, val step: Vec3, val normal: Vec3) {
        val width = step.length
        val into = step.normalized()
    }

    private fun rims(face: Face): List<Edge>? {
        val strip = face.loops.size == 1 && face.edges.size == ends.size * 2
        if (!strip || face.surface !is Plane || face.edges.any { it.curve !is Line }) return null
        return ends.map { v -> face.edges.singleOrNull { it !== edge && (it.startVertex === v || it.endVertex === v) } ?: return null }
    }

    private fun wall(face: Face): Wall? {
        val rims = rims(face) ?: return null
        val far = rims.zip(ends) { rim, v -> if (rim.startVertex === v) rim.endVertex else rim.startVertex }
        val rail = face.edges.singleOrNull { it !== edge && it !in rims } ?: return null
        val step = far.first().position - point
        val opposite = far.last().position - ends.last().position
        val square = (step - opposite).length <= tolerance.linear && abs(axis dot step) <= tolerance.linear
        return if (square) Wall(face, rims, rail, far, step, face.normalAt(point)) else null
    }

    private fun endFaces(walls: List<Wall>): List<Face>? {
        val caps = ends.indices.map { i ->
            val adjacent = walls.map { wall -> body.facesOn(wall.rims[i]).singleOrNull { it !== wall.face } ?: return null }
            adjacent.distinct().singleOrNull() ?: return null
        }
        if (caps.any { it.surface !is Plane }) return null
        val square = caps.all { (it.normalAt(point) cross axis).length <= tolerance.angular }
        val raised = (caps.first().normalAt(point) dot caps.last().normalAt(point)) > 0.0
        return caps.takeIf { square && raised && it.first() !== it.last() }
    }

    private class Contact(val wall: Wall, val rail: Edge, val feet: List<Vertex>, val left: List<Edge>) {
        fun remaining(): List<Face> = if (left.isEmpty()) {
            emptyList()
        } else {
            val loop = closedLoop(left + wall.rail + rail, wall.face.surface, wall.face.forward)
            listOf(wall.face.withLoops(listOf(loop)))
        }
    }

    private fun Contact.at(i: Int, use: Coedge, arc: Edge): List<Coedge> {
        val inward = use.endVertex === ends[i]
        val rest = left.getOrNull(i)?.let { Coedge(it, !inward) }
        val turn = if (inward) Coedge(arc, arc.startVertex === feet[i]) else null
        return listOfNotNull(rest, turn)
    }

    private fun Wall.contact(distance: Double): Contact {
        if (distance == width) return Contact(this, rail, far, emptyList())
        val feet = ends.map { Vertex(it.position + into * distance) }
        return Contact(this, segment(feet.first(), feet.last()), feet, feet.zip(far, ::segment))
    }

    private class Section(val centre: Vec3, val sides: List<Contact>)

    private fun tangentFrom(a: Wall, b: Wall): Double? {
        val height = -(a.step dot b.normal)
        if (height <= tolerance.linear || (b.step dot a.normal) >= -tolerance.linear) return null
        val setback = radius * (1.0 + (a.into dot b.into)) * a.width / height
        if (setback <= a.width + tolerance.linear) return null
        val span = height * (2 * radius - height)
        return if (span > 0.0) (a.step dot b.into) + sqrt(span) else null
    }

    private fun section(a: Wall, b: Wall): Section? {
        val tangent = tangentFrom(a, b) ?: return null
        val distance = minOf(tangent, b.width)
        val remaining = b.width - distance
        if (distance <= tolerance.linear || (remaining > 0.0 && remaining <= tolerance.linear)) return null
        val centre = if (distance == b.width) throughBoth(a, b) ?: return null else b.into * distance - b.normal * radius
        val hits = listOf(a.contact(a.width), b.contact(distance))
        return Section(point + centre, hits).takeIf(::fits)
    }

    private fun throughBoth(a: Wall, b: Wall): Vec3? {
        val half = (b.step - a.step) / 2.0
        val along = half.normalized()
        val middle = (b.step + a.step) / 2.0
        val away = middle - along * (middle dot along)
        val square = radius * radius - (half dot half)
        return if (square > 0.0 && away.length > tolerance.linear) middle + away.normalized() * sqrt(square) else null
    }

    private fun fits(cut: Section): Boolean = cut.sides.all { contact ->
        val arm = contact.feet.first().position - cut.centre
        val outward = arm dot contact.wall.normal
        val along = arm dot contact.wall.into
        abs(arm.length - radius) <= tolerance.linear && outward > tolerance.linear && along <= tolerance.linear
    }

    private fun clear(cut: Section, caps: List<Face>): Boolean {
        val hull = ends.map { it.position } + cut.sides.flatMap { it.feet.map(Vertex::position) }
        val local = caps + cut.sides.map { it.wall.face }
        val sides = prism(cut)
        return RibClearance(hull, tolerance, sides).clear(local, meeting)
    }

    // The entire cap is inside the triangle bounded by the two walls and its chord.
    private fun prism(cut: Section): List<Pair<Vec3, Vec3>> {
        val (a, b) = cut.sides.map { it.feet.first().position }
        val span = b - a
        val normal = (axis cross span).normalized()
        val out = if (((point - a) dot normal) < 0.0) normal else -normal
        return listOf(
            a to out,
            point to cut.sides.first().wall.normal,
            point to cut.sides.last().wall.normal,
            point to -axis,
            ends.last().position to axis,
        )
    }

    private fun changed(cap: Face, i: Int, cut: Section, arc: Edge): Face {
        val sides = cut.sides.associateBy { it.wall.rims[i] }
        val loops = cap.loops.map { loop ->
            if (loop.coedges.none { it.edge in sides }) {
                loop
            } else {
                Loop(loop.coedges.flatMap { use -> sides[use.edge]?.at(i, use, arc) ?: listOf(use) })
            }
        }
        return cap.withLoops(loops)
    }

    private fun rounded(cut: Section, caps: List<Face>, name: String): Body? {
        val (a, b) = cut.sides
        val frame = Frame.fromZ(cut.centre, axis, a.feet.first().position - cut.centre)
        val cylinder = Cylinder(frame, radius)
        val arcs = ends.indices.map { i ->
            val ring = Circle(frame.copy(origin = cut.centre + (ends[i].position - point)), radius)
            along(ring, a.feet[i], b.feet[i], ends[i].position)
        }
        val loop = closedLoop(arcs + listOf(a.rail, b.rail), cylinder, true)
        val label = listOf(a, b).map { it.wall.face.name.value }.sorted().joinToString("|", "$name[", "]")
        val fillet = Face(cylinder, true, listOf(loop), FaceName(label))
        val walls = cut.sides.associate { it.wall.face to it.remaining() }
        val plates = caps.mapIndexed { i, cap -> cap to listOf(changed(cap, i, cut, arcs[i])) }.toMap()
        val result = carriedBody(body, walls + plates, listOf(fillet))
        return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    fun made(name: String): Body? {
        val sides = body.facesOn(edge).mapNotNull(::wall).sortedBy(Wall::width)
        if (sides.size != 2) return null
        val caps = endFaces(sides) ?: return null
        val cut = section(sides.first(), sides.last())
        return if (cut != null && clear(cut, caps)) rounded(cut, caps, name) else null
    }
}
