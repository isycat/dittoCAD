package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.math.hypot

internal class CavityBands(
    private val core: Body,
    private val fit: Tolerance,
    private val edges: (Aabb, Double) -> List<Edge> = core::edgesMeeting,
) {
    // Tightening the fit would attach one end of an existing straight seam and leave the other loose.
    fun needsSourceFit(wall: Body): Boolean = fit.linear > LOOSEST_FIT && wall.facesMeeting(core.bounds, fit.linear).any { face ->
        val cone = face.surface as? Cone
        cone != null && follows(face, cone)
    }

    private fun follows(face: Face, cone: Cone): Boolean {
        val ends = face.edges.mapNotNull { edge ->
            (edge.curve as? Circle)?.takeIf { edge.isClosed }?.let { (it.frame.origin - cone.frame.origin) dot cone.frame.z }
        }
        if (ends.size != 2 || face.edges.size != ends.size) return false
        val span = ends.min()..ends.max()
        return edges(face.bounds, fit.linear).any { edge ->
            edge.curve is Line && split(edge, cone, span)
        }
    }

    private fun split(edge: Edge, cone: Cone, span: ClosedFloatingPointRange<Double>): Boolean {
        val a = edge.startVertex.position
        val b = edge.endVertex.position
        val da = abs(cone.signedDistance(a))
        val db = abs(cone.signedDistance(b))
        if (maxOf(da, db) > fit.linear || (da <= LOOSEST_FIT) == (db <= LOOSEST_FIT)) return false
        val centre = edge.midpoint - cone.frame.origin
        val radial = centre - cone.frame.z * (centre dot cone.frame.z)
        if (radial.length <= fit.linear) return false
        val unit = radial.normalized()
        val margin = fit.linear * hypot(1.0, cone.slope)

        // The chord bounds the radius above and the projection on one radial direction bounds it below.
        fun within(p: Vec3): Boolean {
            val offset = p - cone.frame.origin
            val height = offset dot cone.frame.z
            val low = (offset dot unit) - (cone.radius + height * cone.slope)
            return height in span && low >= -margin && cone.signedDistance(p) <= fit.linear
        }
        return within(a) && within(b) && within(edge.curve.point(edge.start)) && within(edge.curve.point(edge.end))
    }
}
