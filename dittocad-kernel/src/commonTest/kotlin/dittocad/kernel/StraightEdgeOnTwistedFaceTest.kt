package dittocad.kernel

import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A file writes a straight edge on a B-spline face whose normal turns along it, as a twisted face's ruling is: carried
 * with the face, the edge goes as far out as the face at each of its points, not as a line moved along its middle's
 * normal, which misses its corners (the Voron toolhead's faces by face 439).
 */
class StraightEdgeOnTwistedFaceTest {
    @Test
    fun aStraightEdgeOnATwistedFaceGoesWithTheFaceAllAlongIt() {
        // z = x y over the unit square: its lines of y are straight, its normal turning along each.
        val twisted = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)), listOf(Vec3(1.0, 0.0, 0.0), Vec3(1.0, 1.0, 1.0))),
        )
        val (from, to) = Vec3(0.0, HALF, 0.0) to Vec3(1.0, HALF, HALF)
        val chord = to - from
        val edge = Edge(Line(from, chord.normalized()), 0.0, chord.length, Vertex(from), Vertex(to))
        val face = Face(twisted, true, emptyList(), FaceName("twisted"))
        val beside = Face(twisted, true, emptyList(), FaceName("beside"))
        val offset = OffsetMove({ if (it === face) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = offset.carriedAlong(edge, face, beside, MOVE)
        (0..CHECKS).map { from + chord * (it.toDouble() / CHECKS) }.forEach { p ->
            val went = p + face.normalAt(p) * MOVE
            val miss = carried.point(carried.parameter(went)).distanceTo(went)
            assertTrue(miss <= MISS, "the edge's point at $p went $miss off where the face took it")
        }
    }

    private companion object {
        const val HALF = 0.5
        const val MOVE = 0.05
        const val CHECKS = 20
        const val MISS = 1e-6
    }
}
