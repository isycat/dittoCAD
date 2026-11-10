package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt

/** Each face moved along its outward normal by [distanceOf] it, onto its surface's offset. */
internal class OffsetMove(private val distances: (Face) -> Double, private val tolerance: Tolerance) : SurfaceMove {
    override fun distanceOf(face: Face): Double = distances(face)

    /** [face]'s surface moved by its distance along its outward normal, which is its natural normal or that turned round. */
    override fun surfaceOf(face: Face): Surface {
        val along = distances(face) * if (face.forward) 1.0 else -1.0
        val radius = when (val surface = face.surface) {
            is Plane -> null
            is Cylinder -> surface.radius + along
            is Sphere -> surface.radius + along
            is Torus -> surface.minor + along
            is Pipe -> surface.radius + along
            is Cone -> surface.radius + along * sqrt(1.0 + surface.slope * surface.slope)
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "offsetting a ${surface::class.simpleName} face (a chamfer across a curved edge, a set-back corner) is not built yet",
                faces = listOf(face.name),
            )
        }
        if (radius != null && face.surface !is Cone && radius <= tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "an offset that closes a curved face up, as one of radius no larger than the distance, is not built yet",
                faces = listOf(face.name),
            )
        }
        return face.surface.offset(along)
    }

    /**
     * A smooth edge's curve moved [distance] along the faces' shared [normal]: a line along it, a circle along its axis
     * and out from it. Its span is found again between its moved corners, which the faces at its ends may have moved along it.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        val normal = a.normalAt(edge.midpoint)
        val distance = distances(a)
        if (abs(distance - distances(b)) > tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "faces that meet smoothly moved by different distances are not built yet",
                listOf(edge.midpoint),
            )
        }
        val moved = when (val curve = edge.curve) {
            is Line -> Line(curve.origin + normal * distance, curve.direction)
            is Circle -> {
                val at = curve.point(edge.start)
                val radial = (at - curve.frame.origin).normalized()
                val (axial, outward) = (normal dot curve.frame.z) to (normal dot radial)
                if ((normal - curve.frame.z * axial - radial * outward).length > SMOOTH_NORMALS) {
                    fail(FailureKind.UNSUPPORTED_GEOMETRY, "offsetting a smooth edge that turns off its circle's plane is not built yet")
                }
                Circle(
                    curve.frame.copy(origin = curve.frame.origin + curve.frame.z * (axial * distance)),
                    curve.radius + outward * distance,
                )
            }
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "offsetting a smooth edge along a ${curve::class.simpleName} is not built yet",
                listOf(edge.midpoint),
            )
        }
        return moved
    }
}
