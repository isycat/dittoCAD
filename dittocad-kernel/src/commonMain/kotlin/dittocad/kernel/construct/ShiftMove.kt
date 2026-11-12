package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * The face [shifted] carried by [by], its surface moved whole and unturned, every other face keeping its surface and
 * meeting it anew: a hole moved across the plate it goes through. A shift made in steps is [onItsWay] at all but the
 * last: a hole on its way across another crosses its rim, and only where it comes to rest is asked for.
 */
internal class ShiftMove(private val shifted: FaceName, private val by: Vec3, override val onItsWay: Boolean = false) : SurfaceMove {
    private val shift = Transform.translation(by)

    // How far the face goes along its own normal at its middle, where the search for its corners starts.
    override fun distanceOf(face: Face): Double = if (face.name == shifted) face.normalAt(face.edges.first().midpoint) dot by else 0.0

    override fun surfaceOf(face: Face): Surface = if (face.name == shifted) face.surface.transformed(shift) else face.surface

    /** A smooth edge between faces the shift leaves as they were stays; one along the shifted face is not built yet. */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (a.name != shifted && b.name != shifted) return edge.curve
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "moving a face that meets another smoothly is not built yet", listOf(edge.midpoint))
    }
}
