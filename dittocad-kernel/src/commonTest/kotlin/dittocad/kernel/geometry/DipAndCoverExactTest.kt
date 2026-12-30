package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Exactness and locality checks for scalar spline evaluations ([pointAt], [normalAt], [offsetPointAt],
 * [signedAndGapInto]), primitive dip-search buffers ([SpreadStarts], [DipRecord]), and parameter-space patch cover
 * searches ([tracedBranches]).
 */
class DipAndCoverExactTest {
    private fun ridgedSurface(spansU: Int, spansV: Int, rational: Boolean): BSplineSurface {
        val knotsU = List(4) { 0.0 } + List(spansU - 1) { it + 1.0 } + List(4) { spansU.toDouble() }
        val knotsV = List(4) { 0.0 } + List(spansV - 1) { it + 1.0 } + List(4) { spansV.toDouble() }
        val rows = spansU + 3
        val cols = spansV + 3
        val net = List(rows) { i ->
            List(cols) { j -> Vec3(i * 0.5, j.toDouble(), 0.8 * sin(i * 2.1) + 0.2 * cos(j * 0.9)) }
        }
        val weights = List(rows) { i -> List(cols) { j -> 1.0 + 0.15 * sin(i * 1.1 + j * 0.7) } }.takeIf { rational }
        return BSplineSurface(3, 3, knotsU, knotsV, net, weights)
    }

    private fun ruledRidgedSurface(spansU: Int): BSplineSurface {
        val knotsU = List(4) { 0.0 } + List(spansU - 1) { it + 1.0 } + List(4) { spansU.toDouble() }
        val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = spansU + 3
        val net = List(rows) { i ->
            val z = 0.8 * sin(i * 2.1)
            listOf(Vec3(i * 0.5, 0.0, z), Vec3(i * 0.5, 2.0, z))
        }
        return BSplineSurface(3, 1, knotsU, knotsV, net)
    }

    @Test
    fun scalarEvaluationsMatchVectorResultsToTheLastBit() {
        val out = DoubleArray(2)
        for (rational in listOf(false, true)) {
            val surface = ridgedSurface(4, 3, rational)
            val offset = OffsetSurface(surface, 0.25)
            for (k in 0 until 24) {
                val uv = Vec2(4.0 * ((k * 0.618034) % 1.0), 3.0 * ((k * 0.414214) % 1.0))
                val expectedPoint = surface.point(uv)
                val expectedNormal = surface.normal(uv)
                val scalarPoint = surface.pointAt(uv.x, uv.y)
                val scalarNormal = surface.normalAt(uv.x, uv.y)
                assertEquals(expectedPoint.x.toBits(), scalarPoint.x.toBits())
                assertEquals(expectedPoint.y.toBits(), scalarPoint.y.toBits())
                assertEquals(expectedPoint.z.toBits(), scalarPoint.z.toBits())
                assertEquals(expectedNormal.x.toBits(), scalarNormal.x.toBits())
                assertEquals(expectedNormal.y.toBits(), scalarNormal.y.toBits())
                assertEquals(expectedNormal.z.toBits(), scalarNormal.z.toBits())

                val expectedOffset = expectedPoint + expectedNormal * 0.25
                val scalarOffset = offset.point(uv.x, uv.y)
                assertEquals(expectedOffset.x.toBits(), scalarOffset.x.toBits())
                assertEquals(expectedOffset.y.toBits(), scalarOffset.y.toBits())
                assertEquals(expectedOffset.z.toBits(), scalarOffset.z.toBits())

                val query = expectedPoint + expectedNormal * (0.35 - 0.1 * (k % 5)) + Vec3(0.07, -0.05, 0.03)
                val delta = query - expectedPoint
                val expectedSigned = delta dot expectedNormal
                val expectedGap = delta.length
                surface.signedAndGapInto(query, uv, out)
                assertEquals(expectedSigned.toBits(), out[0].toBits())
                assertEquals(expectedGap.toBits(), out[1].toBits())
            }
        }
    }

    @Test
    fun ridgedDipSearchFindsNearestConsistentlyAcrossRepeatedRuns() {
        for (rational in listOf(false, true)) {
            val surface = ridgedSurface(6, 4, rational)
            val sought = List(40) { k ->
                val uv = Vec2(6.0 * ((k * 0.618034) % 1.0), 4.0 * ((k * 0.414214) % 1.0))
                surface.point(uv) + Vec3(0.3 * sin(k * 1.3), 0.0, 0.4 + 0.6 * ((k * 0.7548777) % 1.0))
            }
            val firstPass = sought.map { surface.parameters(it) }
            assertTrue(surface.modelled > 0L, "ridged surface must exercise dip modelling")
            val fresh = ridgedSurface(6, 4, rational)
            val secondPass = sought.map { fresh.parameters(it) }
            for (k in sought.indices) {
                assertEquals(firstPass[k].x.toBits(), secondPass[k].x.toBits())
                assertEquals(firstPass[k].y.toBits(), secondPass[k].y.toBits())
                val foundGap = surface.point(firstPass[k]).distanceTo(sought[k])
                val sampleUv = Vec2(6.0 * ((k * 0.618034) % 1.0), 4.0 * ((k * 0.414214) % 1.0))
                assertTrue(foundGap <= surface.point(sampleUv).distanceTo(sought[k]) + Tolerance.DEFAULT.linear)
            }
        }
        val ruled = ruledRidgedSurface(6)
        val probe = ruled.point(Vec2(3.2, 1.0)) + Vec3(0.35, 0.0, 0.7)
        val found = ruled.parameters(probe)
        assertTrue(ruled.point(found).distanceTo(probe) <= ruled.point(Vec2(3.2, 1.0)).distanceTo(probe) + Tolerance.DEFAULT.linear)
    }

    @Test
    fun coverSearchTracesSplineWithPlaneAndSplineAccurately() {
        val sheet = ridgedSurface(4, 3, rational = false)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val region = Aabb(Vec3(0.5, 0.5, -1.0), Vec3(2.5, 3.0, 1.0))
        val planeCurves = tracedBranches(plane, sheet, region, past = 0.0).curves
        assertTrue(planeCurves.isNotEmpty())
        for (curve in planeCurves) {
            val traced = assertIs<IntersectionCurve>(curve)
            for (p in traced.trace.points) {
                assertTrue(abs(plane.signedDistance(p)) <= Tolerance.DEFAULT.linear)
                assertTrue(abs(sheet.signedDistance(p)) <= Tolerance.DEFAULT.linear)
            }
        }

        val tilted = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            List(3) { i ->
                List(3) { j -> Vec3(0.5 + i * 1.2, 0.5 + j * 1.2, -0.3 + i * 0.25 + j * 0.15) }
            },
        )
        val splineCurves = tracedBranches(tilted, sheet, region, past = 0.0).curves
        assertTrue(splineCurves.isNotEmpty())
        for (curve in splineCurves) {
            val traced = assertIs<IntersectionCurve>(curve)
            for (p in traced.trace.points) {
                assertTrue(abs(tilted.signedDistance(p)) <= Tolerance.DEFAULT.linear)
                assertTrue(abs(sheet.signedDistance(p)) <= Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun localDipAndCoverWorkDoNotGrowWithUnrelatedSpans() {
        val counts = listOf(12, 1_000)
        val dipMetrics = counts.map { spans ->
            val surface = ridgedSurface(spans, 2, rational = false)
            val sought = List(16) { k ->
                val uv = Vec2(4.0 + ((k * 0.618034) % 1.0), 0.5 + ((k * 0.414214) % 1.0))
                surface.point(uv) + Vec3(0.3 * sin(k * 1.3), 0.0, 0.4 + 0.5 * ((k * 0.7548777) % 1.0))
            }
            val beforeModelled = surface.modelled
            val results = sought.map { surface.parameters(it) }
            (surface.modelled - beforeModelled) to results
        }
        assertTrue(dipMetrics.first().first > 0L, "local dip search must model dips")
        assertEquals(dipMetrics.first().first, dipMetrics.last().first, "dip modelling does not grow with unrelated spans")
        assertEquals(dipMetrics.first().second, dipMetrics.last().second, "local dip results are identical")

        val coverMetrics = counts.map { spans ->
            val surface = ridgedSurface(spans, 2, rational = false)
            val plane = Plane(Frame(Vec3(0.0, 0.0, 0.15), Vec3.X, Vec3.Y))
            val region = Aabb(Vec3(2.2, 0.8, -0.8), Vec3(3.0, 2.2, 0.8))
            val beforeCells = TracingWork.cells
            val beforeSlots = TracingWork.cornerSlots
            val curves = tracedBranches(plane, surface, region, past = 0.0).curves
            assertTrue(curves.isNotEmpty())
            (TracingWork.cells - beforeCells) to (TracingWork.cornerSlots - beforeSlots)
        }
        assertTrue(coverMetrics.first().first > 0L)
        assertTrue(coverMetrics.first().second > 0L)
        assertEquals(coverMetrics.first().second, coverMetrics.last().second, "cover corner slots do not grow with unrelated spans")
        assertTrue(coverMetrics.last().first <= coverMetrics.first().first, "cover cells do not grow with unrelated spans")
    }
}
