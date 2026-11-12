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
 * The flat face [turned] turned by [angle] radians, right-handed about the line [hinge], one of its edges or any line
 * not square to it: the face's plane turns about the line as a rigid plane would, and every other face keeps its
 * surface, meeting it anew.
 */
internal class TurnMove(
    private val turned: FaceName,
    private val hinge: Line,
    private val angle: Double,
    private val tolerance: Tolerance,
) : SurfaceMove {
    private val turn = Transform.rotation(hinge.direction.normalized(), angle, hinge.origin)

    // How far the turned face's middle goes along its normal, where the search for its corners starts.
    override fun distanceOf(face: Face): Double {
        if (face.name != turned) return 0.0
        val plane = face.surface as? Plane ?: return 0.0
        val corners = face.edges.map { it.startVertex.position }
        val middle = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.coerceAtLeast(1).toDouble()
        return Plane(plane.frame.transformed(turn)).let { -it.signedDistance(middle) / (it.frame.z dot plane.frame.z) }
    }

    override fun surfaceOf(face: Face): Surface {
        if (face.name != turned) return face.surface
        val plane = face.surface as? Plane ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "turning a ${face.surface::class.simpleName} face is not built yet",
            faces = listOf(face.name),
            remedy = "turn a flat face",
        )
        if (abs(abs(hinge.direction.normalized() dot plane.frame.z) - 1.0) <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "a line square to the face only spins it in its own plane",
                faces = listOf(face.name),
                remedy = "turn the face about an edge or a line along it",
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
