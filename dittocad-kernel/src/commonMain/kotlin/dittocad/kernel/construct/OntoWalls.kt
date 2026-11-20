package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * The sides of a slab laid on the walls of the face that swept it: each side [onto] the surface of the wall beside the
 * edge it rose from, held the way [forward] says, so the slab is what the face sweeps where its walls run on as they
 * lie, leaning or curved. The slab's ends keep their planes, and every side passes through the edge it rose from, so a
 * corner starts where it was.
 */
internal class OntoWalls(private val onto: Map<FaceName, Pair<Surface, Boolean>>) : SurfaceMove {
    override fun surfaceOf(face: Face): Surface = onto[face.name]?.first ?: face.surface

    override fun forwardOf(face: Face): Boolean = onto[face.name]?.second ?: face.forward

    override fun distanceOf(face: Face): Double = 0.0

    /** Sides that meet smoothly keep meeting so only where neither leans: the curve between two walls is not looked for. */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (a.name !in onto && b.name !in onto) return edge.curve
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a slab whose sides meet smoothly laid on its walls is not built yet", listOf(edge.midpoint))
    }
}
