package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val PIECES = 30
private const val SIDE = 30.0

/** One whole search, for the rim's first point; searched for from the whole patch, each of its 33 points took one. */
private const val MOST_SEARCHES = 1L

/**
 * A face on a B-spline patch of many pieces, its rim drawn in the patch's parameters for the check: each point of an
 * edge is searched for from the one before it along the edge, which lies beside it on the patch, not from the whole
 * spread of the patch's points (drawing such rims was a quarter of the RC buggy file's read).
 */
class WarmRimTest {
    @Test
    fun aRimIsDrawnFromPointToPoint() {
        val count = PIECES + 3
        // Flat, its control points spread unevenly along x and y so the patch's parameters are not its coordinates.
        val at = { k: Int -> SIDE * k / (count - 1) + sin(k * 1.3) * 0.2 }
        val net = (0 until count).map { i -> (0 until count).map { j -> Vec3(at(i), at(j), 0.0) } }
        val knots = List(4) { 0.0 } + (1 until PIECES).map { it.toDouble() } + List(4) { PIECES.toDouble() }
        val patch = BSplineSurface(3, 3, knots, knots, net)
        val rim = Circle(Frame(Vec3(SIDE / 2, SIDE / 2, 0.0), Vec3.X, Vec3.Y), SIDE / 3)
        val corner = Vertex(rim.point(0.0))
        val loop = Loop(listOf(Coedge(Edge(rim, 0.0, 2 * PI, corner, corner), true)))
        val face = Face(patch, true, listOf(loop), FaceName("flat"))
        val before = patch.searches
        face.rim.strays
        val asked = patch.searches - before
        assertTrue(asked <= MOST_SEARCHES, "the rim searched the whole patch $asked times")
    }
}
