package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A B-spline curve keeps its knots, control points and weights once, as the numbers it is evaluated from: kept as the
 * lists it was given as well, each knot was boxed and each point kept twice, the RC buggy's 6,000 curves (2026-12-03).
 */
class BSplineCurveHeldJvmTest {
    private fun points(count: Int) = (0 until count).map { Vec3(it.toDouble(), (it * it % 7).toDouble(), (it % 3).toDouble()) }

    private fun knots(count: Int) =
        List(DEGREE + 1) { 0.0 } + (1 until count - DEGREE).map { it.toDouble() } + List(DEGREE + 1) { (count - DEGREE).toDouble() }

    private fun weights(count: Int) = List(count) { 1.0 + it % 2 }

    private fun curve(count: Int) = BSplineCurve(DEGREE, knots(count), points(count), weights(count))

    @Test
    fun aCurveKeepsItsNumbersOnce() {
        // What one more control point, with its knot and its weight, adds to what a curve keeps: its numbers alone.
        val more = (retainedBytes(curve(MANY)) - retainedBytes(curve(FEW))).toDouble() / (MANY - FEW)
        assertTrue(more <= NUMBERS * Double.SIZE_BYTES + SLACK, "$more bytes kept for each control point")
    }

    @Test
    fun itsListsAreReadFromItsNumbers() {
        val curve = curve(FEW)
        assertEquals(points(FEW), curve.points)
        assertEquals(knots(FEW), curve.knots)
        assertEquals(weights(FEW), curve.weights)
        assertEquals(curve, curve(FEW))
        assertEquals(curve.hashCode(), curve(FEW).hashCode())
        assertEquals(curve, curve.copy())
        assertTrue(curve != curve.copy(weights = null))
    }

    private companion object {
        const val DEGREE = 3
        const val FEW = 40
        const val MANY = 400

        /** A control point's three numbers, its weight and its knot, and the basis's reciprocal knot gaps, one a degree. */
        const val NUMBERS = 5 + DEGREE + 1

        /** Rounding of the arrays' sizes. Kept as the lists given as well, a point took 96 bytes more. */
        const val SLACK = 1.0
    }
}
