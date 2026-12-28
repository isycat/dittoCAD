package dittocad.kernel.construct

import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/** A flat end moved on past the bore its walls run into, where [FaceMoves.moved] refuses. */
internal object PastBore {
    // A direct move can continue past a bore by adding a wall. The range ends at the last move with the old walls.
    fun extended(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, going: () -> Boolean): Body = try {
        FaceMoves.moved(body, face, distance, tolerance, going = going)
    } catch (refused: FailureException) {
        if (refused.failure.trace != null || !distance.isFinite() || distance <= tolerance.linear) throw refused
        carriedPast(body, face, distance, tolerance, going) ?: throw refused
    }

    private fun carriedPast(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, going: () -> Boolean): Body? {
        val end = body.faceCalled(face) ?: return null
        val travel =
            tangentTravel(body, end, tolerance)?.takeIf { it > tolerance.linear && distance - it > tolerance.linear } ?: return null
        whileWanted(going)
        val touching = outcomeOf { FaceMoves.moved(body, face, travel, tolerance, going = going) }.orNull()
        val cap = touching?.faceCalled(face) ?: return null
        val normal = end.normalAt(end.edges.first().midpoint)
        val tangent = tangentEdge(touching, cap, normal, tolerance) ?: return null
        whileWanted(going)
        val made = SteppedPlane(touching, cap, tolerance).carried(normal * (distance - travel))
        return made?.takeIf { whole -> whole.facesOn(tangent).any { it.surface is Plane } }?.closedUp(body)
    }

    private fun tangentEdge(touching: Body, cap: Face, normal: Vec3, tolerance: Tolerance): Edge? = cap.edges.singleOrNull { edge ->
        edge.curve is Line && touching.facesOn(edge).any { wall ->
            wall.surface is Cylinder && (wall.normalAt(edge.midpoint) + normal).length <= tolerance.angular
        }
    }

    private fun tangentTravel(body: Body, end: Face, tolerance: Tolerance): Double? {
        val plane = end.surface as? Plane ?: return null
        val uses = end.loops.singleOrNull()?.coedges ?: return null
        val walls = uses.map { use -> body.facesOn(use.edge).singleOrNull { it !== end } ?: return null }
        val bore = walls.singleOrNull { it.surface is Cylinder } ?: return null
        if (bore.forward || walls.any { it !== bore && it.surface !is Plane }) return null
        val cylinder = bore.surface as Cylinder
        val normal = end.normalAt(plane.frame.origin)
        if (abs(cylinder.frame.z dot normal) > tolerance.angular) return null
        return cylinder.radius + ((cylinder.frame.origin - plane.frame.origin) dot normal)
    }
}
