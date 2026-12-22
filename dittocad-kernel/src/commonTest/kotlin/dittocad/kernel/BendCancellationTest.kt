package dittocad.kernel

import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.lineSplineRoots
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BendCancellationTest {
    private fun trough(spans: Int): BSplineSurface {
        val ends = (0..spans).map(Int::toDouble)
        return BSplineSurface(
            1,
            2,
            listOf(ends.first()) + ends + ends.last(),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            ends.map { x -> listOf(Vec3(x, -1.0, 1.0), Vec3(x, 0.0, -1.0), Vec3(x, 1.0, 1.0)) },
        )
    }

    @Test
    fun onlyTheNearbySpanIsSplitAndItsPiecesAreReused() {
        val counts = listOf(10, 1000).map { spans ->
            val spline = trough(spans)
            val sample = spline.point(Vec2(0.5, 0.5))
            val bends = spline.bends
            val before = TracingWork.pieces
            fun count(): Int {
                var calls = 0
                val fits = whileStillWanted({ true.also { calls++ } }) { bends.fits(sample, 0.01) { false } }
                assertFalse(fits)
                return calls
            }
            val cold = count()
            val made = TracingWork.pieces - before
            assertTrue(made > 1)
            val warm = count()
            assertTrue(cold > warm)
            assertEquals(made, TracingWork.pieces - before)
            assertFailsWith<DroppedException> {
                whileStillWanted({ false }) { bends.fits(sample, 0.01) { false } }
            }
            made to warm
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aBroadQueryCanStopWhileReadingOnlyCachedSpans() {
        val spans = 1000
        val spline = trough(spans)
        val bends = spline.bends
        val sample = spline.point(Vec2(spans / 2.0, 0.5))
        assertTrue(bends.fits(sample, spans.toDouble()) { true })
        val before = TracingWork.pieces
        var visited = 0
        assertFailsWith<DroppedException> {
            whileStillWanted({ visited == 0 }) {
                bends.fits(sample, spans.toDouble()) {
                    visited++
                    true
                }
            }
        }
        assertTrue(visited in 1 until spans)
        assertEquals(before, TracingWork.pieces)
    }

    @Test
    fun differentLinesCanUseTheSamePatchBoundsUntilTheWorkerLetsGo() {
        val surface = trough(10)
        val y = -0.3
        fun cross(height: Double): Long {
            val before = TracingWork.bendSearches
            val line = Line(Vec3(0.3, y, height), -Vec3.Z)
            val hits = lineSplineRoots(line, 0.0, height + 1.0, surface, Tolerance.DEFAULT)
            assertEquals(height - y * y, requireNotNull(hits).single(), Tolerance.DEFAULT.linear)
            return TracingWork.bendSearches - before
        }
        try {
            val cold = cross(2.0)
            assertTrue(cold > 0)
            assertEquals(0L, cross(3.0))
            forgetLately()
            assertEquals(cold, cross(2.0))
        } finally {
            forgetLately()
        }
    }
}
