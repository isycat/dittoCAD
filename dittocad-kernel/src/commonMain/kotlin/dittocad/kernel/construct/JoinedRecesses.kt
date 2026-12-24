package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.touches
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class JoinedRecesses(
    private val original: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val incident: (Body, Edge) -> List<Face> = Body::facesOn,
) {
    fun repair(cavity: Body, cap: Face): Body? {
        val plane = cap.surface as? Plane ?: return null
        val frame = if (cap.forward) plane.frame else Frame(plane.frame.origin, plane.frame.x, -plane.frame.y)
        return outcomeOf { replace(cavity, cap, frame) }.orNull()
    }

    private fun replace(cavity: Body, cap: Face, frame: Frame): Body? {
        val reader = RecessRings(cavity, frame, fit, incident)
        val marks = cap.loops.mapNotNull { reader.read(cap, it, thickness) }
        val depth = marks.firstOrNull()?.depth ?: return null
        val copied = CopiedRims(original, frame.z * thickness, fit)
        val same = marks.all { abs(it.depth - depth) <= fit.linear && it.rings.all(copied::matches) }
        return if (same) carve(cavity, cap, frame, marks, depth) else null
    }

    private fun carve(cavity: Body, cap: Face, frame: Frame, marks: List<RecessMark>, depth: Double): Body? {
        val loops = marks.flatMap { it.rings }
        val (tool, lid) = cutter(cap, frame, loops, depth) ?: return null
        val rims = marks.mapTo(mutableSetOf()) { it.rim }
        val blank = cap.withLoops(cap.loops.filterNot { it in rims })
        val covers = RecessClearance(thickness, fit).covers(lid, loops) && onSurface(cavity, lid)
        val removed = marks.flatMapTo(mutableSetOf()) { it.faces }
        val reach = removed.fold(tool.bounds) { box, face -> box.union(face.bounds) }
        val clear = confined(cavity, reach, removed + cap)
        val inside = blank.loops.isNotEmpty() && blank.locate(lid.edges.first().midpoint, fit) == Containment.INSIDE
        val patch = Patch(cap, blank, removed)
        return if (covers && clear && inside) splice(cavity, patch, tool, lid) else null
    }

    private fun onSurface(cavity: Body, lid: Face): Boolean = lid.loops.all { loop ->
        cavity.touches(loop.coedges.first().edge.midpoint, fit)
    }

    private fun cutter(cap: Face, frame: Frame, loops: List<Loop>, depth: Double): Pair<Body, Face>? {
        val profile = RecessOutline(frame, thickness, fit).joined(loops) ?: return null
        val name = "${cap.name.value}.recess"
        val tool = Prisms.of(frame, profile, -depth, name, fit).orNull() ?: return null
        return tool.faceCalled(FaceName("$name.${ExtrusionRoles.TOP}"))?.let { tool to it }
    }

    // The box encloses the swept sides too. Every untouched rim has a neighbour outside the patch.
    private fun confined(cavity: Body, box: Aabb, patch: Set<Face>): Boolean = !cavity.anyFaceMeeting(box, fit.linear) {
        it !in patch && !clearOf(it, box)
    }

    private fun clearOf(face: Face, box: Aabb): Boolean = when (val surface = face.surface) {
        is Cylinder, is Plane -> abs(surface.signedDistance(box.center)) > box.size.length / 2 + fit.linear
        else -> false
    }

    private class Patch(val cap: Face, val blank: Face, val removed: Set<Face>)

    private fun splice(cavity: Body, patch: Patch, tool: Body, lid: Face): Body? {
        val cap = patch.cap
        val cut = patch.blank.withLoops(patch.blank.loops + lid.loops.first().reversed())
        val changes = patch.removed.associateWith { emptyList<Face>() } + (cap to listOf(cut))
        val islands = lid.loops.drop(1).mapIndexed { index, loop ->
            Face(cap.surface, cap.forward, listOf(loop.reversed()), FaceName("${lid.name.value}.island$index"), cap.origins)
        }
        val walls = tool.faces.filterNot { it === lid }.map { face ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name)
        }
        val made = carriedBody(cavity, changes, islands + walls)
        return made.takeIf { BodyCheck.soundSince(it, listOf(cavity), fit) }
    }
}

private class RecessMark(val rim: Loop, val depth: Double, val rings: List<Loop>, val faces: Set<Face>)

private class RecessRings(
    private val cavity: Body,
    private val frame: Frame,
    private val fit: Tolerance,
    private val incident: (Body, Edge) -> List<Face>,
) {
    private class Ring(val other: Face, val loop: Loop, val sides: Set<Face>)

    fun read(cap: Face, rim: Loop, thickness: Double): RecessMark? {
        val outer = ring(cap, rim) ?: return null
        val depth = depthOf(outer.other) ?: return null
        val shallow = depth > fit.linear && depth < thickness - fit.linear
        val inward = !Prisms.profileOf(cap.withLoops(listOf(rim)), frame, fit).outer.isCounterclockwise
        return if (shallow && inward) mark(rim, outer, depth) else null
    }

    private fun mark(rim: Loop, outer: Ring, depth: Double): RecessMark? {
        val floor = outer.other
        val islands = floor.loops.filterNot { it === outer.loop }.map { island(floor, it) ?: return null }
        val faces = outer.sides + floor + islands.flatMap { it.sides + it.other }
        return RecessMark(rim, depth, listOf(rim) + islands.map { it.loop }, faces)
    }

    private fun island(floor: Face, loop: Loop): Ring? {
        val ring = ring(floor, loop) ?: return null
        val height = depthOf(ring.other) ?: return null
        return ring.takeIf { abs(height) <= fit.linear && it.other.loops.size == 1 }
    }

    private fun depthOf(face: Face): Double? {
        val plane = face.surface as? Plane ?: return null
        val normal = face.normalAt(plane.frame.origin)
        val depth = (frame.origin - plane.frame.origin) dot frame.z
        return depth.takeIf { (normal dot frame.z) > 0.0 && (normal cross frame.z).length <= fit.angular }
    }

    private fun ring(from: Face, rim: Loop): Ring? {
        val ends = rim.coedges.map { use ->
            val owner = across(from, use.edge) ?: return null
            val end = opposite(owner, use.edge) ?: return null
            owner to end
        }
        val sides = ends.mapTo(mutableSetOf()) { it.first }
        val edges = ends.mapTo(mutableSetOf()) { it.second }
        val other = ends.map { (wall, edge) -> across(wall, edge) ?: return null }.distinct().singleOrNull() ?: return null
        val loop = other.loops.singleOrNull { it.coedges.size == ends.size && it.coedges.all { use -> use.edge in edges } }
        val closed = sides.all { wall -> cavity.facesBeside(wall).all { it === from || it === other || it in sides } }
        return loop?.takeIf { closed && sides.size == ends.size }?.let { Ring(other, it, sides) }
    }

    private fun across(face: Face, edge: Edge) = incident(cavity, edge).singleOrNull { it !== face }

    private fun opposite(wall: Face, edge: Edge): Edge? {
        if (wall.loops.size != 1 || !square(wall)) return null
        val ends = wall.edges.filter { rail ->
            val line = rail.curve as? Line
            line == null || (line.direction cross frame.z).length > fit.angular
        }
        return ends.singleOrNull { it !== edge }?.takeIf { ends.size == 2 }
    }

    private fun square(face: Face): Boolean = when (val surface = face.surface) {
        is Plane -> abs(surface.frame.z dot frame.z) <= fit.angular
        is BSplineSurface -> surface.sweepWay(fit)?.let { (it cross frame.z).length <= fit.angular } == true
        else -> false
    }
}
