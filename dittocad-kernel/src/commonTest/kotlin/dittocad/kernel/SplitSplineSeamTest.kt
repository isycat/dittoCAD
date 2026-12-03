package dittocad.kernel

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Two pieces of one face either side of a seam, as a file writes a round in two B-spline pieces across a section: alike
 * in bend, so nothing bends them apart, their normals as far apart along the seam as the file fitted them. Within the
 * faces they part by far less than the file's fit, and they meet smoothly; read as a crease, a resize searched where the
 * two cross and found nothing, a second or so on a file's B-splines.
 */
class SplitSplineSeamTest {
    @Test
    fun filePiecesFittedThatNearMeetSmoothly() {
        val (left, right, seam) = pieces(FITTED, ::spline)
        assertTrue(smoothAlong(seam, left, right, Tolerance.DEFAULT))
    }

    @Test
    fun filePiecesAtAClearAngleCrease() {
        val (left, right, seam) = pieces(CREASED, ::spline)
        assertFalse(smoothAlong(seam, left, right, Tolerance.DEFAULT))
    }

    @Test
    fun exactPiecesThatFarApartCrease() {
        // Faces kernel-made exactly are held to the resolution, not to a file's fit.
        val (left, right, seam) = pieces(FITTED, ::plane)
        assertFalse(smoothAlong(seam, left, right, Tolerance.DEFAULT))
    }

    /** Two unit squares sharing the edge along y at x = 0, the right one tilted up by [angle] about it. */
    private fun pieces(angle: Double, surfaceOf: (List<Vec3>) -> Surface): Triple<Face, Face, Edge> {
        val rise = kotlin.math.tan(angle)
        val (a, b) = Vertex(Vec3(0.0, 0.0, 0.0)) to Vertex(Vec3(0.0, 1.0, 0.0))
        val (l0, l1) = Vertex(Vec3(-1.0, 0.0, 0.0)) to Vertex(Vec3(-1.0, 1.0, 0.0))
        val (r0, r1) = Vertex(Vec3(1.0, 0.0, rise)) to Vertex(Vec3(1.0, 1.0, rise))
        val seam = line(a, b)
        val left = Face(
            surfaceOf(listOf(l0, l1, a, b).map { it.position }),
            true,
            listOf(Loop(listOf(Coedge(line(l0, a), true), Coedge(seam, true), Coedge(line(l1, b), false), Coedge(line(l0, l1), false)))),
            FaceName("left"),
        )
        val right = Face(
            surfaceOf(listOf(a, b, r0, r1).map { it.position }),
            true,
            listOf(Loop(listOf(Coedge(line(a, r0), true), Coedge(line(r0, r1), true), Coedge(line(b, r1), false), Coedge(seam, false)))),
            FaceName("right"),
        )
        return Triple(left, right, seam)
    }

    private fun line(from: Vertex, to: Vertex): Edge {
        val way = to.position - from.position
        return Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
    }

    /** A flat B-spline of one degree each way through [corners]: u from the first two to the last two. */
    private fun spline(corners: List<Vec3>): Surface =
        BSplineSurface(1, 1, KNOTS, KNOTS, listOf(listOf(corners[0], corners[1]), listOf(corners[2], corners[3])))

    private fun plane(corners: List<Vec3>): Surface {
        val (x, y) = (corners[2] - corners[0]).normalized() to (corners[1] - corners[0]).normalized()
        return Plane(Frame(corners[0], x, y))
    }

    private companion object {
        val KNOTS = listOf(0.0, 0.0, 1.0, 1.0)

        /** The angle a file leaves between two pieces of one round it fitted, in radians. */
        const val FITTED = 1e-5

        /** A clear crease, though small. */
        const val CREASED = 1e-2
    }
}
