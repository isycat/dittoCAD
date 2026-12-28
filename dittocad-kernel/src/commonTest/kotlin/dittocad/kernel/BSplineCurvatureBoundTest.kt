package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.curvature
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A bound on a B-spline curve's curvature over a stretch, from its derivatives' control points: never below the
 * curvature anywhere on the stretch, and none where the curve turns a corner at a knot it repeats.
 */
class BSplineCurvatureBoundTest {
    private fun mostBent(curve: BSplineCurve, from: Double, to: Double): Double =
        (0..SAMPLES).maxOf { curve.curvature(from + (to - from) * it / SAMPLES).length }

    @Test
    fun theBoundIsNeverBelowTheCurvature() {
        val curve = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 2.0, 0.0), Vec3(3.0, 2.0, 1.0), Vec3(4.0, 0.0, 1.0), Vec3(6.0, 1.0, 0.0)),
        )
        listOf(0.0 to 1.0, 0.1 to 0.4, 0.45 to 0.9, 0.6 to 0.7).forEach { (from, to) ->
            val bound = curve.curvatureOver(from, to)
            assertTrue(bound >= mostBent(curve, from, to), "bound $bound over $from to $to")
        }
        assertTrue(curve.curvatureOver(0.6, 0.7).isFinite(), "a short stretch that runs one way has a bound")
    }

    @Test
    fun aTrimOneRepresentableNumberFromAKnotKeepsABound() {
        val curve = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(16.0, 0.0, 16.0), Vec3(17.0, 0.0, 16.0), Vec3(19.0, 0.0, 17.0), Vec3(21.0, 0.0, 20.0), Vec3(22.0, 0.0, 22.0)),
        )
        val left = 0.5.nextDown()
        val right = 0.5.nextUp()
        listOf(left to 0.75, 0.25 to right, left to right).forEach { (from, to) ->
            val bound = curve.curvatureOver(from, to)
            assertTrue(bound.isFinite() && bound >= mostBent(curve, from, to))
            assertEquals(bound, curve.curvatureOver(to, from))
        }
    }

    @Test
    fun aTurnThatStopsAtTheMiddleStillHasNoBound() {
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(Vec3.ZERO, Vec3.X, Vec3.ZERO))
        assertEquals(Double.POSITIVE_INFINITY, curve.curvatureOver(0.0, 1.0))
    }

    @Test
    fun aCornerAtARepeatedKnotHasNoBoundAndASmoothJoinHasOne() {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0)
        val start = listOf(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 1.0, 0.0), Vec3(2.0, 1.0, 0.0))
        val end = listOf(Vec3(4.0, 0.0, 0.0), Vec3(5.0, 2.0, 0.0), Vec3(6.0, 2.0, 1.0))
        val corner = BSplineCurve(3, knots, start + Vec3(3.0, 3.0, 0.0) + end)
        assertEquals(Double.POSITIVE_INFINITY, corner.curvatureOver(0.5, 1.5))
        val smooth = BSplineCurve(
            3,
            knots,
            start + Vec3(3.0, 1.0, 0.0) + listOf(Vec3(4.0, 1.0, 0.0), Vec3(5.0, 2.0, 0.0), Vec3(6.0, 2.0, 1.0)),
        )
        val bound = smooth.curvatureOver(0.5, 1.5)
        assertTrue(bound.isFinite() && bound >= mostBent(smooth, 0.5, 1.5), "bound $bound across the smooth join")
    }

    @Test
    fun aWeightedArcIsBoundedByItsOwnBend() {
        // A quarter of a circle of radius two and half a quarter of an ellipse, each as a weighted quadratic.
        val half = kotlin.math.sqrt(0.5)
        val circle = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(2.0, 0.0, 0.0), Vec3(2.0, 2.0, 0.0), Vec3(0.0, 2.0, 0.0)),
            listOf(1.0, half, 1.0),
        )
        val ellipse = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(3.0, 0.0, 0.0), Vec3(3.0, 1.0, 0.0), Vec3(0.0, 1.0, 0.0)),
            listOf(1.0, half, 1.0),
        )
        listOf(
            circle to (0.0 to 1.0),
            circle to (0.2 to 0.3),
            ellipse to (0.0 to 1.0),
            ellipse to (0.6 to 0.9),
        ).forEach { (curve, stretch) ->
            val (from, to) = stretch
            val bound = curve.curvatureOver(from, to)
            assertTrue(bound >= mostBent(curve, from, to), "bound $bound over $from to $to")
        }
        assertTrue(circle.curvatureOver(0.2, 0.3).isFinite() && ellipse.curvatureOver(0.6, 0.9).isFinite(), "short stretches are bounded")
    }

    @Test
    fun aTrimAcrossOneKnotKeepsTheBendOfAWeightedCurve() {
        val knots = List(4) { 0.0 } + (0..6).map(Int::toDouble) + List(4) { 6.0 }
        val points = List(10) { i -> Vec3(i.toDouble(), sin(i * 0.7), cos(i * 0.5)) }
        val curve = BSplineCurve(4, knots, points, List(points.size) { i -> 1.0 + 0.125 * sin(i.toDouble()) })
        val at = 2.0
        val bend = curve.curvature(at).length
        val bound = curve.curvatureOver(at.nextDown(), at.nextUp())
        assertTrue(bend > 0.0 && bound >= bend && bound.isFinite())
        assertEquals(bound, curve.curvatureOver(at.nextUp(), at.nextDown()))
    }

    @Test
    fun theOtherSpansAddNoControlsToTheBound() {
        fun read(spans: Int): Pair<Double, Long> {
            val knots = List(3) { 0.0 } + (0..spans).map(Int::toDouble) + List(3) { spans.toDouble() }
            val curve = BSplineCurve(3, knots, List(spans + 3) { i -> Vec3(i.toDouble(), i.toDouble() * i, 0.0) })
            val before = SplineWork.bendControls
            val bound = curve.curvatureOver(3.125, 3.75)
            val read = SplineWork.bendControls - before
            assertTrue(bound.isFinite() && bound >= mostBent(curve, 3.125, 3.75))
            assertEquals(4L, read)
            return bound to read
        }
        assertEquals(read(10), read(1000))
    }

    private companion object {
        const val SAMPLES = 2000
    }
}
