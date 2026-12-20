package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face

// A plane separating the cut and a nearby face proves the two cannot cross inside the removed wedge.
internal class RibClearance(private val hull: List<Vec3>, private val tolerance: Tolerance, private val sides: List<Pair<Vec3, Vec3>>) {
    fun clear(local: List<Face>, meeting: (Aabb, Double) -> List<Face>): Boolean {
        val own = local.toSet()
        return meeting(Aabb.of(hull), tolerance.linear).all { face ->
            face in own || separated(face) || sides.any { (o, n) -> outside(face, o, n) }
        }
    }

    private fun separated(face: Face): Boolean {
        val plane = face.surface as? Plane ?: return false
        val d = hull.map(plane::signedDistance)
        return d.all { it <= tolerance.linear } || d.all { it >= -tolerance.linear }
    }

    private fun outside(face: Face, origin: Vec3, normal: Vec3): Boolean {
        fun beyond(point: Vec3) = ((point - origin) dot normal) >= -tolerance.linear
        if (hull.any { ((it - origin) dot normal) > tolerance.linear }) return false
        if (face.bounds.reachAlong(origin, -normal) <= tolerance.linear) return true
        return when (val surface = face.surface) {
            is BSplineSurface -> surface.net.all { row -> row.all(::beyond) }
            is Plane -> face.edges.all { edge ->
                edge.curve is Line && beyond(edge.startVertex.position) && beyond(edge.endVertex.position)
            }
            else -> false
        }
    }
}
