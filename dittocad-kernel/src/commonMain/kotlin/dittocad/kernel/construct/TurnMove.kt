package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * The flat face [turned] turned by [angle] radians, right-handed about the line [hinge], which lies in it: the face
 * keeps the hinge where it is and leans about it, and every other face keeps its surface, meeting it anew.
 */
internal class TurnMove(
    private val turned: FaceName,
    private val hinge: Line,
    private val angle: Double,
    private val tolerance: Tolerance,
) : SurfaceMove {
    private val turn = Transform.rotation(hinge.direction.normalized(), angle, hinge.origin)

    // A turn moves a face along its normal by nothing at its hinge: corners start where they were.
    override fun distanceOf(face: Face): Double = 0.0

    override fun surfaceOf(face: Face): Surface {
        if (face.name != turned) return face.surface
        val plane = face.surface as? Plane ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "turning a ${face.surface::class.simpleName} face is not built yet",
            faces = listOf(face.name),
            remedy = "turn a flat face",
        )
        val along = hinge.direction.normalized()
        if (abs(plane.signedDistance(hinge.origin)) > tolerance.linear ||
            abs(along dot plane.frame.z) > tolerance.angular
        ) {
            fail(
                FailureKind.INVALID_INPUT,
                "the line a face turns about must lie in the face's plane",
                faces = listOf(face.name),
                remedy = "turn the face about one of its own straight edges",
            )
        }
        return Plane(plane.frame.transformed(turn))
    }

    /** A smooth edge between faces the turn leaves as they were stays as it was; one along the turned face is not built yet. */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (a.name != turned && b.name != turned) return edge.curve
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "turning a face that meets another smoothly is not built yet",
            listOf(edge.midpoint),
        )
    }
}
