package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TURNS = 20
private const val PIECES_A_TURN = 8
private const val PIECES = TURNS * PIECES_A_TURN
private const val RADIUS = 5.0
private const val PITCH = 1.5

/** How far about the axis the plane through it is turned, so no knot of the edge lies on it. */
private const val TURNED = 0.3

/** The most the edge is asked for where it crosses the plane, a quarter above what it takes. */
private const val CROSSING_ASKS = 8_000L

/** The most the wall is asked by an edge that runs clear of it, a quarter above what it takes. */
private const val CLEAR_ASKS = 730L

/**
 * A cubic that winds [TURNS] times about the z axis, its parameter from nothing to one over its whole length as a file
 * writes a thread's edge: its points lie about the axis an eighth of a turn apart, rising with [PITCH].
 */
private fun helicalEdge(): BSplineCurve = BSplineCurve(
    3,
    List(4) { 0.0 } + (1 until PIECES).map { it.toDouble() / PIECES } + List(4) { 1.0 },
    (0 until PIECES + 3).map { i ->
        (2 * PI * i / PIECES_A_TURN).let { angle -> Vec3(RADIUS * cos(angle), RADIUS * sin(angle), PITCH * i / PIECES_A_TURN) }
    },
)

/**
 * A file's edge along a thread is one B-spline of hundreds of pieces whose parameter runs from nothing to one, however
 * many times it winds. A plane through the thread's axis crosses it twice a turn, and a cut is closed only when every
 * crossing is found: looked at as often as an arc of that span of parameter, it showed a handful of them.
 */
class HelicalEdgeTest {
    @Test
    fun aPlaneThroughTheAxisCrossesAWindingEdgeTwiceATurn() {
        val edge = helicalEdge()
        val plane = Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3(cos(TURNED), sin(TURNED), 0.0)))
        val before = edge.evaluations
        val met = curveSurfaceContact(edge, edge.from, edge.to, plane, Tolerance.DEFAULT).parameters
        val asked = edge.evaluations - before
        // The edge ends a quarter of a turn past its last whole one, past the plane once more.
        assertEquals(2 * TURNS + 1, met.size, "crossings of $TURNS turns: $met")
        assertEquals(met.sorted(), met, "the crossings in the order the edge runs")
        met.forEach { assertTrue(abs(plane.signedDistance(edge.point(it))) <= 1e-9, "the edge at $it lies on the plane") }
        assertTrue(asked <= CROSSING_ASKS, "the crossings took $asked evaluations of the edge")
    }

    /** An edge is asked how far it lies from a B-spline surface only where it may reach it, as a ray is. */
    @Test
    fun aWindingEdgeClearOfAWallAsksItLittle() {
        val edge = helicalEdge()
        val (low, high) = longCurve(PIECES) to longCurve(PIECES, PITCH * TURNS)
        val wall = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), low.knots, listOf(low.points, high.points))
        // The first search near each piece spreads that piece's points to start from, once.
        curveSurfaceContact(edge, edge.from, edge.to, wall, Tolerance.DEFAULT)
        val before = wall.evaluations
        val met = curveSurfaceContact(edge, edge.from, edge.to, wall, Tolerance.DEFAULT).parameters
        val asked = wall.evaluations - before
        assertEquals(emptyList(), met, "the edge stays ${20.0 - RADIUS} mm and more from the wall")
        assertTrue(asked <= CLEAR_ASKS, "the edge clear of the wall took $asked evaluations of the wall")
    }
}
