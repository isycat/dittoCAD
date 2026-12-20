package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs

// When a convex land meets two concave flanks tangentially, its normals enter their open disks.
internal class TangentLand(
    private val body: Body,
    private val asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit by lazy { asked.over(body) }

    fun raised(name: FaceName, distance: Double): Body? {
        if (distance <= asked.linear || !distance.isFinite()) return null
        val face = body.faceCalled(name)?.takeIf { it.forward } ?: return null
        val land = face.surface as? Cylinder ?: return null
        val edges = face.loops.singleOrNull()?.coedges?.map { it.edge } ?: return null
        val sides = edges.filter { it.curve is Line }
        val ends = edges.filter { it.curve is Circle }
        if (sides.size != 2 || ends.size != 2 || sides.size + ends.size != edges.size) return null
        val flat = ends.all { across(face, land, it) }
        val clear = flat && sides.all { enters(face, land, it, distance) }
        return if (clear) RadialStep(body, face, asked, neighbours).moved(distance) else null
    }

    private fun across(face: Face, land: Cylinder, edge: Edge): Boolean {
        val other = neighbours(edge).singleOrNull { it !== face } ?: return false
        val plane = other.surface as? Plane ?: return false
        return (plane.frame.z cross land.frame.z).length <= fit.angular
    }

    private fun enters(face: Face, land: Cylinder, edge: Edge, distance: Double): Boolean {
        val wall = neighbours(edge).singleOrNull { it !== face } ?: return false
        val side = wall.surface as? Cylinder ?: return false
        if (wall.forward || (side.frame.z cross land.frame.z).length > fit.angular) return false
        val separation = land.frame.offAxis(side.frame.origin)
        val touches = abs(separation - (land.radius + side.radius)) <= fit.linear
        return touches && distance < side.radius - fit.linear && smoothAlong(edge, face, wall, fit)
    }
}
