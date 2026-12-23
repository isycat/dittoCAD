package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.abs

// When a bore opens at its bottom the inner wall stops on that plane, leaving an annulus around the hole.
internal class BoreOpening private constructor(
    val side: Face,
    private val disk: Face,
    private val axis: Frame,
    private val height: Double,
) {
    fun tool(wall: Double, fit: Tolerance): Body? {
        val bore = side.surface as Cylinder
        return Solids.cylinder(bore.radius + wall, height, "shell.hole", axis, fit).orNull()
    }

    fun opens(stock: Body, made: Body, wall: Double, fit: Tolerance): Boolean = disk.interiorPoints().any { p ->
        val behind = p - disk.normalAt(p) * wall
        disk.locate(p, fit) == Containment.INSIDE && made.locate(p, fit) == Containment.OUTSIDE &&
            stock.locate(behind, fit) == Containment.INSIDE && made.locate(behind, fit) == Containment.OUTSIDE
    }

    companion object {
        fun from(face: Face, fit: Tolerance, adjacent: (Edge) -> List<Face>): BoreOpening? {
            val edge = face.loops.singleOrNull()?.coedges?.singleOrNull()?.edge ?: return null
            val rim = edge.curve as? Circle ?: return null
            val side = adjacent(edge).singleOrNull { it !== face } ?: return null
            val end = side.edges.singleOrNull { it !== edge } ?: return null
            val other = end.curve as? Circle ?: return null
            val disk = face.surface is Plane && !side.forward && edge.isClosed && end.isClosed
            return if (disk) between(face, side, rim, other, fit) else null
        }

        private fun between(face: Face, side: Face, rim: Circle, other: Circle, fit: Tolerance): BoreOpening? {
            val bore = side.surface as? Cylinder ?: return null
            val frame = bore.frame
            val straight = listOf(rim, other).all {
                abs(it.radius - bore.radius) <= fit.linear && frame.offAxis(it.frame.origin) <= fit.linear &&
                    (frame.z cross it.frame.z).length <= fit.angular
            }
            val centre = rim.frame.origin
            val travel = other.frame.origin - centre
            val aligned = (travel dot face.normalAt(centre)) > fit.linear
            val start = if ((travel dot frame.z) > 0) centre else other.frame.origin
            return if (straight && aligned) BoreOpening(side, face, frame.copy(origin = start), abs(travel dot frame.z)) else null
        }
    }
}
