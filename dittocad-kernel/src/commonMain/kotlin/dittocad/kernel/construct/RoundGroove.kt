package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs

internal class RoundGroove(
    private val open: Set<FaceName>,
    private val wall: Double,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face>,
) {
    private fun mate(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face && it.name !in open }

    private fun opposite(face: Face, edge: Edge): Edge? {
        if (face.edges.size != 2 || !edge.isClosed) return null
        return face.edges.singleOrNull { it !== edge && it.isClosed }
    }

    private fun tangent(face: Face, other: Face, edge: Edge) =
        (face.normalAtMiddleOf(edge) - other.normalAtMiddleOf(edge)).length <= fit.angular

    // A tangent annular shoulder keeps the torus major radius at every wall thickness.
    fun follows(plane: Face, loop: Loop): Boolean {
        if (plane.name in open) return false
        val lip = loop.coedges.singleOrNull()?.edge ?: return false
        val fillet = mate(plane, lip) ?: return false
        if (fillet.surface !is Torus || fillet.forward) return false
        val join = opposite(fillet, lip) ?: return false
        val root = mate(fillet, join) ?: return false
        return matches(root, join, fillet, lip, plane) && paired(root, join)
    }

    private fun paired(root: Face, join: Edge): Boolean {
        val edge = opposite(root, join) ?: return false
        val fillet = mate(root, edge) ?: return false
        val lip = opposite(fillet, edge) ?: return false
        val plane = mate(fillet, lip) ?: return false
        return matches(root, edge, fillet, lip, plane)
    }

    private fun matches(root: Face, join: Edge, fillet: Face, lip: Edge, plane: Face): Boolean {
        val tube = root.surface as? Cylinder ?: return false
        val torus = fillet.surface as? Torus ?: return false
        val rim = lip.curve as? Circle ?: return false
        if (!root.forward || fillet.forward || plane.surface !is Plane) return false
        if (!section(tube, torus, rim) || join.curve !is Circle) return false
        return tangent(plane, fillet, lip) && tangent(root, fillet, join) && lands(plane, lip, tube)
    }

    private fun section(tube: Cylinder, torus: Torus, rim: Circle): Boolean {
        val throat = torus.major - torus.minor
        if (tube.radius <= wall + fit.linear || abs(throat - tube.radius) > fit.linear) return false
        return abs(torus.major - rim.radius) <= fit.linear && coaxial(tube, rim)
    }

    private fun coaxial(tube: Cylinder, rim: Circle): Boolean =
        tube.frame.offAxis(rim.frame.origin) <= fit.linear && (tube.frame.z cross rim.frame.z).length <= fit.angular

    private fun lands(plane: Face, lip: Edge, tube: Cylinder): Boolean {
        val edge = opposite(plane, lip) ?: return false
        val land = mate(plane, edge) ?: return false
        val side = land.surface as? Cylinder ?: return false
        val outside = edge.curve as? Circle ?: return false
        val inside = lip.curve as? Circle ?: return false
        return land.forward && side.radius > inside.radius + wall + fit.linear && coaxial(tube, outside)
    }
}
