package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.SplineCrossings
import dittocad.kernel.geometry.SplineCrossingsWork
import dittocad.kernel.geometry.SweepWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.geometry.flatCrossings
import dittocad.kernel.geometry.touchingOnlyAt
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Counted work, O((M + N) log N) scale invariance, and numerical parity tests for geometry hot paths:
 * `SplineCrossings`, `BSplineSweeps`, and `TubesTouching`.
 */
class GeometryHotPathsWorkTest {
    private fun polylineSpline(points: List<Vec3>): BSplineCurve {
        val spans = points.size - 1
        val knots = listOf(0.0) + List(points.size) { it.toDouble() / spans } + 1.0
        return BSplineCurve(1, knots, points)
    }

    @Test
    fun splineCrossingsAvoidsQuadraticChecksAndDoubleRootEvaluations() {
        fun crossingWork(extraSpans: Int): Pair<List<Vec2>, Long> {
            val ptsA = listOf(Vec3(-1.0, -1.0, 0.0), Vec3(1.0, 1.0, 0.0)) +
                List(extraSpans) { k -> Vec3(2.0 + k * 2.0, 1.0 + (k % 2) * 0.5, 0.0) }
            val ptsB = listOf(Vec3(-1.0, 1.0, 0.0), Vec3(1.0, -1.0, 0.0)) +
                List(extraSpans) { k -> Vec3(2.0 + k * 2.0, -2.0 - (k % 2) * 0.5, 0.0) }
            val a = polylineSpline(ptsA)
            val b = polylineSpline(ptsB)
            val before = SplineCrossingsWork.segmentChecks
            val hits = SplineCrossings.of(a, b)
            return hits to (SplineCrossingsWork.segmentChecks - before)
        }

        val (smallHits, smallChecks) = crossingWork(4)
        val (largeHits, largeChecks) = crossingWork(120)
        assertEquals(1, smallHits.size)
        assertEquals(1, largeHits.size)
        assertTrue(smallHits.single().distanceTo(Vec2(0.0, 0.0)) <= 1e-9)
        assertTrue(largeHits.single().distanceTo(Vec2(0.0, 0.0)) <= 1e-9)
        assertEquals(smallChecks, largeChecks, "non-overlapping spans must not trigger extra segment-pair checks")
        assertTrue(largeChecks <= 16L, "BoxTree pruning should test only overlapping crossing segments, got $largeChecks")

        // Single-pass roots evaluation: non-crossing line must evaluate each sample exactly once.
        val curve = polylineSpline(List(31) { i -> Vec3(i.toDouble(), 2.0 + sin(i * 0.3), 0.0) })
        val sampleCount = SplineCrossings.samples(curve).size.toLong()
        val evalsBefore = SplineCrossingsWork.rootEvaluations
        val lineHits = SplineCrossings.withLine(curve, Vec2(0.0, 0.0), Vec2(10.0, 0.0))
        val evals = SplineCrossingsWork.rootEvaluations - evalsBefore
        assertEquals(emptyList(), lineHits)
        assertEquals(sampleCount, evals, "withLine must evaluate each sample once, not twice")
    }

    @Test
    fun sweepProfilesReuseGapEvaluationsAndPreserveAccuracy() {
        val curveA = conicArc(Vec3.ZERO, Vec3(4.0, 0.0, 0.0), Vec3(0.0, 4.0, 0.0), -0.45, 0.55)
        val curveB = polylineSpline(listOf(Vec3(3.0, -1.7, 0.0), Vec3(5.0, 2.3, 0.0)))
        val gapsBefore = SweepWork.gapEvaluations
        val crossings = flatCrossings(curveA, curveB, Vec3.Z, Tolerance.DEFAULT)
        val gaps = SweepWork.gapEvaluations - gapsBefore
        assertEquals(1, crossings.size)
        assertTrue(abs(crossings.single().second.length - 4.0) <= Tolerance.DEFAULT.linear)
        assertTrue(gaps > 0L && gaps < 80L, "golden-section refinement should reuse interior gap evaluations, got $gaps")
    }

    @Test
    fun tubesTouchingPreservesExactGeometricDecisions() {
        val cylA = Cylinder(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y), 1.0)
        val cylTouch = Cylinder(Frame(Vec3(2.0, 0.0, 0.0), Vec3.Z, Vec3.X), 1.0)
        val cylOverlap = Cylinder(Frame(Vec3(1.5, 0.0, 0.0), Vec3.Z, Vec3.X), 1.0)
        val sideA = FaceSide(cylA, Vec2(0.0, -2.0), Vec2(2 * PI, 2.0), Aabb(Vec3(-1.0, -1.0, -2.0), Vec3(1.0, 1.0, 2.0)), emptyList()) {
            true
        }
        val sideTouch = FaceSide(
            cylTouch,
            Vec2(0.0, -2.0),
            Vec2(2 * PI, 2.0),
            Aabb(Vec3(1.0, -2.0, -1.0), Vec3(3.0, 2.0, 1.0)),
            emptyList(),
        ) { true }
        val sideOverlap = FaceSide(
            cylOverlap,
            Vec2(0.0, -2.0),
            Vec2(2 * PI, 2.0),
            Aabb(Vec3(0.5, -2.0, -1.0), Vec3(2.5, 2.0, 1.0)),
            emptyList(),
        ) { true }
        assertTrue(touchingOnlyAt(sideA, sideTouch, listOf(Vec3(1.0, 0.0, 0.0)), 1e-2))
        assertFalse(touchingOnlyAt(sideA, sideOverlap, listOf(Vec3(1.0, 0.0, 0.0)), 1e-2))
    }
}
