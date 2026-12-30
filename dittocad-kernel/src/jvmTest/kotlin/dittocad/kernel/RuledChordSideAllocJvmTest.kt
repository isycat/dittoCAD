package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Isolated allocation checks for [Ruled.clearance] and [Ruled.parameters] on a [ChordSide] cutter side: clearance
 * checks must allocate zero bytes per steady-state call, and scalar parameter searches must stay tightly bounded
 * across 10 vs 1,000 unrelated spline spans.
 */
@Alone
class RuledChordSideAllocJvmTest {
    private val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBytes(): Long = threadBean.getThreadAllocatedBytes(Thread.currentThread().id)

    private fun arcSpline(spans: Int, offsetY: Double, offsetZ: Double): BSplineCurve {
        val knots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val count = knots.size - 4
        val points = List(count) { i ->
            val t = i.toDouble() / (count - 1)
            Vec3(t * 10.0, offsetY + 0.4 * sin(t * 2.0), offsetZ + 0.3 * cos(t * 1.5))
        }
        return BSplineCurve(3, knots, points)
    }

    private fun sideRuled(spans: Int): Ruled {
        val contact = arcSpline(spans, offsetY = 0.0, offsetZ = 0.0)
        val other = arcSpline(spans, offsetY = 0.0, offsetZ = 1.0)
        val pole = arcSpline(spans, offsetY = -1.0, offsetZ = 0.5)
        val far = ChordSide(contact, other, pole, poleInside = true, lift = 1.2, over = 0.2..0.8)
        return Ruled(contact, far, within = 0.2..0.8)
    }

    @Test
    fun clearanceAllocatesZeroBytesAndParametersStayBoundedAcross10And1000Spans() {
        forgetLately()
        val small = sideRuled(spans = 10)
        val large = sideRuled(spans = 1_000)
        val farPoints = Array(16) { i -> Vec3(i * 0.6, 20.0 + i * 0.3, -10.0) }

        repeat(400) {
            for (i in farPoints.indices) {
                small.clearance(farPoints[i])
                large.clearance(farPoints[i])
            }
        }
        val beforeSmallClear = allocatedBytes()
        var acc = 0.0
        repeat(40) {
            for (i in farPoints.indices) acc += small.clearance(farPoints[i])
        }
        val smallClearBytes = allocatedBytes() - beforeSmallClear

        val beforeLargeClear = allocatedBytes()
        repeat(40) {
            for (i in farPoints.indices) acc += large.clearance(farPoints[i])
        }
        val largeClearBytes = allocatedBytes() - beforeLargeClear
        assertTrue(acc > 0.0)
        assertEquals(0L, smallClearBytes, "Ruled.clearance (10 spans) should allocate 0 B, got $smallClearBytes")
        assertEquals(0L, largeClearBytes, "Ruled.clearance (1000 spans) should allocate 0 B, got $largeClearBytes")

        val smallProbes = Array(16) { i ->
            val uv = Vec2(0.15 + i * 0.045, 0.25 + (i % 4) * 0.15)
            small.point(uv) + small.normal(uv) * 0.03
        }
        val largeProbes = Array(16) { i ->
            val uv = Vec2(0.15 + i * 0.045, 0.25 + (i % 4) * 0.15)
            large.point(uv) + large.normal(uv) * 0.03
        }
        repeat(60) {
            for (i in smallProbes.indices) {
                small.parameters(smallProbes[i])
                large.parameters(largeProbes[i])
            }
        }
        val beforeSmallParams = allocatedBytes()
        repeat(20) {
            for (i in smallProbes.indices) small.parameters(smallProbes[i])
        }
        val smallPerParam = (allocatedBytes() - beforeSmallParams) / (20L * smallProbes.size)

        val beforeLargeParams = allocatedBytes()
        repeat(20) {
            for (i in largeProbes.indices) large.parameters(largeProbes[i])
        }
        val largePerParam = (allocatedBytes() - beforeLargeParams) / (20L * largeProbes.size)

        assertTrue(smallPerParam <= MAX_BYTES_PER_SEARCH, "10-span Ruled.parameters allocated $smallPerParam B/call")
        assertTrue(largePerParam <= MAX_BYTES_PER_SEARCH, "1000-span Ruled.parameters allocated $largePerParam B/call")
    }

    private companion object {
        const val MAX_BYTES_PER_SEARCH = 6_000L
    }
}
