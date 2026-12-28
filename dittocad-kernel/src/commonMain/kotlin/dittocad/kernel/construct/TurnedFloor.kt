package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed

internal class TurnedFloor(private val body: Body, private val floor: Face, private val tolerance: Tolerance) {
    private val tag = "${floor.name.value}.turn"
    private val bottom = FaceName("$tag.${ExtrusionRoles.BOTTOM}")
    private val column by lazy { Prisms.of(floor, floor.bounds.size.length, tag, tolerance).orFail() }

    fun through(hinge: Line, angle: Double): Body? {
        if (floor.loops.size != 1) return null
        val plane = floor.surface as? Plane ?: return null
        val walls = panels() ?: return null
        val cap = column.faceCalled(bottom) ?: return null
        val normal = floor.normalAt(plane.frame.origin)
        val move = TurnMove(bottom, hinge, angle, tolerance)
        if (!outward(move.surfaceOf(cap), normal)) return null
        // The two columns share their far cap, so their difference reaches only from the old floor to the new one.
        val past = Resurfacing(column, move, tolerance).result()
        val wedge = Booleans.subtract(past, column, tolerance).orFail()
        if (!reachesOneSide(Booleans.intersect(body, wedge, tolerance).orFail(), plane.frame.origin, normal)) return null
        val names = walls + (bottom to floor.name)
        val cut = wedge.renamed { names[it] ?: it }
        return Booleans.subtract(body, cut, tolerance).orFail().takeIf {
            it.faceCalled(floor.name) != null && BodyCheck.soundSince(it, listOf(body), tolerance)
        }
    }

    /** Whether the floor as [turned] keeps to the side of the old one that [normal] points to, or meets it. */
    private fun outward(turned: Surface, normal: Vec3): Boolean = turned is Plane && (normal dot turned.frame.z) > tolerance.angular &&
        floor.bounds.corners.none { turned.signedDistance(it) < -tolerance.linear }

    /** Whether what is [removed] is one piece between the floor and a flat face of the body that faces the other way. */
    private fun reachesOneSide(removed: Body, at: Vec3, normal: Vec3): Boolean {
        if (removed.shells.size != 1 || removed.faceCalled(floor.name) == null) return false
        val outside = removed.faces.singleOrNull { it.name != floor.name && body.faceCalled(it.name) != null } ?: return false
        return outside.surface is Plane && (outside.normalAt(at) + normal).length <= tolerance.angular
    }

    private fun panels(): Map<FaceName, FaceName>? {
        val loop = floor.loops.singleOrNull() ?: return null
        return loop.coedges.mapIndexed { index, use -> panelOn(use.edge, index) ?: return null }.toMap()
    }

    private fun panelOn(edge: Edge, index: Int): Pair<FaceName, FaceName>? {
        if (edge.curve !is Line && edge.curve !is Circle) return null
        val wall = body.facesOn(edge).singleOrNull { it !== floor } ?: return null
        val panel = column.faceCalled(FaceName("$tag.${ExtrusionRoles.side(0, index)}")) ?: return null
        if (wall.surface !is Plane && wall.surface !is Cylinder) return null
        if (!panel.surface.coincidesWith(wall.surface, tolerance, edge.midpoint)) return null
        if ((panel.normalAtMiddleOf(edge) + wall.normalAtMiddleOf(edge)).length > tolerance.angular) return null
        return panel.name to wall.name
    }
}
