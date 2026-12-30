package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * The sides of a slab laid on the walls of the face that swept it: each side [onto] the surface of the wall beside the
 * edge it rose from, held the way [forward] says, so the slab is what the face sweeps where its walls run on as they
 * lie, leaning or curved. The slab's ends keep their planes, and every side passes through the edge it rose from, so a
 * corner starts where it was. With [flips], sides laid on walls that lean towards each other may take the two corners
 * of a short edge of an end past each other, and the edge is given up for the one the sides at its ends meet on
 * ([EdgeFlips]).
 */
internal class OntoWalls(
    private val onto: Map<FaceName, Pair<Surface, Boolean>>,
    private val tolerance: Tolerance,
    val walks: WallWalks? = null,
    override val flips: Boolean = false,
) : SurfaceMove {
    override fun surfaceOf(face: Face): Surface = onto[face.name]?.first ?: face.surface

    override fun forwardOf(face: Face): Boolean = onto[face.name]?.second ?: face.forward

    override fun distanceOf(face: Face): Double = 0.0


    /**
     * Two sides that meet smoothly rise from a corner of the face straight along the sweep. Laid on walls that touch along
     * a straight line through that corner, as a drafted slot's flat side and its round end touch along a line of the
     * cone, they meet along that line, from the corner to where the slab's far end meets it.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (a.name !in onto && b.name !in onto) return edge.curve
        val (first, second) = surfaceOf(a) to surfaceOf(b)
        val way = if (forwardOf(a) == forwardOf(b)) 1.0 else -1.0
        val on = { at: Vec3 ->
            abs(first.signedDistance(at)) <= tolerance.linear && abs(second.signedDistance(at)) <= tolerance.linear &&
                (first.gradient(at).normalized() - second.gradient(at).normalized() * way).length <= SMOOTH_NORMALS
        }
        if (edge.curve !is Line || start.distanceTo(end) <= tolerance.linear || !listOf(start, (start + end) / 2.0, end).all(on)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a slab whose sides meet smoothly laid on its walls is not built yet",
                listOf(edge.midpoint),
            )
        }
        return Line(start, (end - start).normalized())
    }
}
