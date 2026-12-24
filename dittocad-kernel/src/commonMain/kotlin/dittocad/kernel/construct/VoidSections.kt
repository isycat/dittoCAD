package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal class VoidSections(private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun collapsed(face: Face): Boolean {
        if (face.surface !is Cone && face.surface !is Plane) return false
        val first = face.loops.singleOrNull()?.coedges?.firstOrNull()?.edge ?: return false
        val other = incident(first).singleOrNull { it !== face } ?: return false
        val cone = face.surface as? Cone ?: other.surface as? Cone ?: return false
        val plane = face.surface as? Plane ?: other.surface as? Plane ?: return false
        if (other.loops.size != 1 || face.edges.size != other.edges.size) return false
        return unbounded(cone, plane) && paired(face, other) && face.edges.all { follows(it, cone, plane) }
    }

    private fun paired(a: Face, b: Face): Boolean {
        if (a.edges.toSet() != b.edges.toSet()) return false
        return a.edges.all { edge ->
            val pair = incident(edge)
            pair.size == 2 && a in pair && b in pair
        }
    }

    // A plane cutting both nappes meets the cone in a hyperbola, which cannot bound a two-face void.
    private fun unbounded(cone: Cone, plane: Plane): Boolean {
        val n = plane.frame.z
        val z = cone.frame.z
        return abs(n dot z) + fit.angular < abs(cone.slope) * (n cross z).length
    }

    private fun follows(edge: Edge, cone: Cone, plane: Plane): Boolean = when (val curve = edge.curve) {
        is IntersectionCurve -> {
            val first = curve.first == cone && curve.second == plane
            val second = curve.first == plane && curve.second == cone
            first || second
        }
        is Line -> {
            val a = curve.point(edge.start)
            val b = curve.point(edge.end)
            val flat = abs(plane.signedDistance(a)) <= fit.linear && abs(plane.signedDistance(b)) <= fit.linear
            val from = cone.signedDistance(a)
            // Signed distance to the cone is convex, bounded below by the tangent and above by the chord.
            val low = from + (cone.normal(cone.parameters(a)) dot (b - a))
            val near = minOf(from, low) >= -fit.linear && maxOf(from, cone.signedDistance(b)) <= fit.linear
            flat && near
        }
        else -> false
    }
}
