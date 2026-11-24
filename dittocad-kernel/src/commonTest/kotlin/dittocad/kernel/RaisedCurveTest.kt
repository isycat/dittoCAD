package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.raised
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A curve of pieces raised a degree is the same curve, as smooth at each join as it was: each knot inside it written
 * once more, not as often as the degree, which would let a carried face bent at a join part along it.
 */
class RaisedCurveTest {
    @Test
    fun aCurveOfSmoothPiecesRaisedStaysSmoothAtItsJoins() {
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, THIRD, 2 * THIRD, 1.0, 1.0, 1.0), POINTS)
        val raised = curve.raised()
        assertEquals(3, raised.degree)
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, THIRD, THIRD, 2 * THIRD, 2 * THIRD, 1.0, 1.0, 1.0, 1.0), raised.knots)
        sameCurve(curve, raised)
    }

    /** A rational curve's joins are raised in its weights' space, and stay as smooth. */
    @Test
    fun aRationalCurveOfSmoothPiecesRaisedStaysSmoothAtItsJoins() {
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, HALF, 1.0, 1.0, 1.0), POINTS.take(4), listOf(1.0, 0.7, 1.3, 1.0))
        val raised = curve.raised()
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, HALF, HALF, 1.0, 1.0, 1.0, 1.0), raised.knots)
        sameCurve(curve, raised)
    }

    /** A join where the curve turns, written as often as the degree, is written as often as the new degree. */
    @Test
    fun aJoinWhereTheCurveTurnsStaysAJoinWhereItTurns() {
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, HALF, HALF, 1.0, 1.0, 1.0), POINTS)
        val raised = curve.raised()
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, HALF, HALF, HALF, 1.0, 1.0, 1.0, 1.0), raised.knots)
        sameCurve(curve, raised)
    }

    private fun sameCurve(curve: BSplineCurve, raised: BSplineCurve) = (0..SAMPLES).forEach { i ->
        val t = i.toDouble() / SAMPLES
        assertTrue(curve.point(t).distanceTo(raised.point(t)) <= NEAR, "at $t the raised curve is where the curve was")
    }

    private companion object {
        const val THIRD = 1.0 / 3.0
        const val HALF = 0.5
        const val SAMPLES = 60
        const val NEAR = 1e-9
        val POINTS = listOf(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 2.0, 0.5), Vec3(3.0, 2.5, -1.0), Vec3(4.0, 0.5, 0.0), Vec3(6.0, 1.0, 2.0))
    }
}
