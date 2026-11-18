package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * Each face moved along its outward normal by [distanceOf] it, onto its surface's offset. Where every face moves as one,
 * an offset or a shell's hollow, a curved face whose radius the move takes to nothing closes up and the faces round it
 * meet ([closing]); a face moved alone does not, since the faces round it stay and would not meet where it was.
 */
internal class OffsetMove(
    private val distances: (Face) -> Double,
    private val tolerance: Tolerance,
    override val closing: Boolean = false,
    override val flips: Boolean = closing,
    override val merges: Boolean = false,
) : SurfaceMove {
    override fun distanceOf(face: Face): Double = distances(face)

    /** The radius [face]'s surface has once moved, where it has one that the move takes towards nothing. */
    private fun radiusOf(face: Face): Double? {
        val along = distances(face) * if (face.forward) 1.0 else -1.0
        return when (val surface = face.surface) {
            is Cylinder -> surface.radius + along
            is Sphere -> surface.radius + along
            is Torus -> surface.minor + along
            is Pipe -> surface.radius + along
            else -> null
        }
    }

    /** A curved face closes up where the move takes its radius to nothing or past it. */
    override fun closesUp(face: Face): Boolean = closing && shut(face)

    private fun shut(face: Face): Boolean = radiusOf(face)?.let { it <= tolerance.linear } ?: false

    /** Whether [surface] has an offset of its kind whatever its size: a plane, a cone, a B-spline or a B-spline's offset. */
    private fun offsetsAlong(surface: Surface): Boolean = when (surface) {
        is Plane, is Cone, is BSplineSurface, is OffsetSurface -> true
        else -> false
    }

    /** A face written as a B-spline, or its offset, folds over itself where the move takes it in past the radius it bends at. */
    private fun folds(face: Face): Boolean {
        val along = distances(face) * if (face.forward) 1.0 else -1.0
        return when (val surface = face.surface) {
            is BSplineSurface -> surface.foldsOffset(along)
            is OffsetSurface -> surface.base.foldsOffset(surface.distance + along)
            else -> false
        }
    }

    /**
     * [face]'s surface moved by its distance along its outward normal, which is its natural normal or that turned round.
     * A face moved by nothing keeps its surface, of whatever kind.
     */
    override fun surfaceOf(face: Face): Surface {
        val surface = face.surface
        if (distances(face) == 0.0) return surface
        if (!offsetsAlong(surface) && radiusOf(face) == null) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "offsetting a ${surface::class.simpleName} face (a chamfer across a curved edge, a set-back corner) is not built yet",
                faces = listOf(face.name),
            )
        }
        if (shut(face) || folds(face)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a move of one face that closes a curved face up or folds it over itself, as one moved in by its radius or more, is not built yet",
                faces = listOf(face.name),
            )
        }
        return surface.offset(distances(face) * if (face.forward) 1.0 else -1.0)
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
        // Faces that stay keep the curve they touch along; beside a flat face the shared normal is the plane's all along.
        val flat = listOf(a, b).any { it.surface is Plane }
        val moved = if (distance == 0.0) {
            edge.curve
        } else {
            when (val curve = edge.curve) {
                is Line -> Line(curve.origin + normal * distance, curve.direction)
                is Circle -> {
                    // Where the normal was taken: it turns with the circle, by the same share along and out all round.
                    val radial = (edge.midpoint - curve.frame.origin).normalized()
                    val (axial, outward) = (normal dot curve.frame.z) to (normal dot radial)
                    if ((normal - curve.frame.z * axial - radial * outward).length > SMOOTH_NORMALS) {
                        fail(
                            FailureKind.UNSUPPORTED_GEOMETRY,
                            "offsetting a smooth edge that turns off its circle's plane is not built yet",
                        )
                    }
                    Circle(
                        curve.frame.copy(origin = curve.frame.origin + curve.frame.z * (axial * distance)),
                        curve.radius + outward * distance,
                    )
                }
                else -> if (flat) {
                    curve.transformed(Transform.translation(normal * distance))
                } else {
                    fail(
                        FailureKind.UNSUPPORTED_GEOMETRY,
                        "offsetting a smooth edge along a ${curve::class.simpleName} is not built yet",
                        listOf(edge.midpoint),
                    )
                }
            }
        }
        return moved
    }

    /**
     * The seam between two pieces of one surface moved alike, as the halves a file writes a hole's wall in, carried with
     * them: where the two touch all along, a corner on the seam is placed by the seam and the face that crosses it.
     */
    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? {
        val at = edge.midpoint
        val alike = a !== b && abs(distances(a) - distances(b)) <= tolerance.linear && (a.normalAt(at) dot b.normalAt(at)) > 0.0
        return if (alike && a.surface.coincidesWith(b.surface, tolerance, at)) tried { smooth(edge, a, b, at, at) } else null
    }
}
