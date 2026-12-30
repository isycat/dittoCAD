package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.abs

/**
 * A groove's round floor cut deeper, as one of the grooves of a knurl: the floor, a cylinder curving away from the
 * solid, runs out of the solid at both ends, and the faces either side of it along its length lie wholly within its
 * new radius, so that cut deeper it takes them away whole. Its offset then bounds all that goes: the body less the
 * solid cylinder of the new radius about the floor's axis, run through the body.
 */
internal object DeepenedGrooves {
    /** [body] with [face] cut [distance] in, where it is such a groove's floor; null elsewhere. */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val floor = body.faceNamed(face)?.takeIf { !it.forward && distance < 0.0 }
        val cylinder = floor?.surface as? Cylinder
        val groove = cylinder?.let { Groove(body, floor, it, it.radius - distance, tolerance.over(body)) }
        return groove?.takeIf { it.takesItsSides && it.runsOut }?.cut(tolerance)
    }

    private class Groove(val body: Body, val floor: Face, cylinder: Cylinder, val radius: Double, val worked: Tolerance) {
        private val axis = cylinder.frame
        private val sides = floor.edges.filter(::along)
        private val ends = floor.edges.filterNot(::along)
        private val middle = floor.edges.map { height(it.midpoint) }.average()
        private val toolName = "${floor.name.value}.deeper"

        /** Whether the faces along the floor's length lie wholly within the new radius, every corner of theirs. */
        val takesItsSides: Boolean
            get() {
                val taken = sides.flatMap(::beside).distinct()
                val corners = taken.flatMap { it.edges }.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
                return ends.isNotEmpty() && taken.isNotEmpty() && corners.all { offAxis(it) < radius }
            }

        /** Whether the solid stops at each end of the floor: the face there faces on along the axis, away from the floor. */
        val runsOut: Boolean
            get() = ends.all { end ->
                val outward = if (height(end.midpoint) > middle) axis.z else -axis.z
                beside(end).all { (it.normalAt(end.midpoint) dot outward) > worked.angular }
            }

        /** The body less the solid cylinder of the new radius run through it, where that leaves a sound solid. */
        fun cut(tolerance: Tolerance): Body? {
            val reach = (body.bounds.max - body.bounds.min).length
            val start = axis.origin + axis.z * (middle - reach)
            val tool = Solids.cylinder(radius, 2.0 * reach, toolName, Frame(start, axis.x, axis.y), tolerance).orNull()
                ?.let { solid -> Body(solid.faces.map(::asFloor)) }
            val cut = tool?.let { Booleans.subtract(body, it, tolerance).orNull() }
            return cut?.let(::simplified)?.takeIf(::fits)
        }

        private fun simplified(cut: Body): Body {
            val changed = cut.facesSince(body)
            if (changed.isEmpty()) return cut
            val seen = LinkedHashSet<Face>()
            changed.forEach { seed -> if (seed !in seen) seen.addAll(reachable(seed) { it.edges.flatMap(cut::facesOn) }) }
            val shell = seen.sortedWith(cut.inBodyOrder)
            val merged = Simplifier(worked, untouched = shell.filterTo(LinkedHashSet(), body::holds)).run(shell)
            val kept = merged.toCollection(LinkedHashSet())
            val removed = shell.filter { it !in kept }
            val added = merged.filterNot(cut::holds)
            return if (removed.isEmpty() && added.isEmpty()) cut else carriedBody(cut, removed.associateWith { emptyList() }, added)
        }

        /** Whether nothing of the tool's ends is left, every new corner lies on the new floor, and the solid is sound. */
        private fun fits(made: Body): Boolean {
            val changed = made.facesSince(body)
            val fresh = changed
                .flatMapTo(LinkedHashSet()) { it.edges }
                .flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
                .filter { it !in body.facesAt }
                .map { it.position }
                .filter { p -> noOldCornerNear(p) }
            return changed.none { it.name.value.startsWith(toolName) } &&
                fresh.all { abs(offAxis(it) - radius) <= worked.linear } &&
                BodyCheck.soundSince(made, listOf(body), worked)
        }

        private fun noOldCornerNear(p: Vec3): Boolean = body.edgesMeeting(Aabb(p.x, p.y, p.z, p.x, p.y, p.z), worked.linear).none { edge ->
            edge.startVertex.position.distanceTo(p) <= worked.linear ||
                edge.endVertex.position.distanceTo(p) <= worked.linear
        }

        private fun asFloor(face: Face): Face =
            if (face.surface is Cylinder) Face(face.surface, face.forward, face.loops, floor.name, floor.origins) else face

        private fun beside(edge: Edge): List<Face> = body.facesOf[edge].orEmpty().filter { it !== floor }

        private fun height(p: Vec3): Double = (p - axis.origin) dot axis.z

        private fun offAxis(p: Vec3): Double = (p - axis.origin).let { it - axis.z * (it dot axis.z) }.length

        /** Whether [edge] is a straight line along the floor's axis, as its sides are. */
        private fun along(edge: Edge): Boolean {
            val (from, to) = edge.startVertex.position to edge.endVertex.position
            val chord = to - from
            return chord.length > worked.linear &&
                abs(abs(chord.normalized() dot axis.z) - 1.0) <= worked.angular &&
                edge.midpoint.distanceTo((from + to) / 2.0) <= worked.linear
        }
    }
}
