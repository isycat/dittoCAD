package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.framed
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Isolated allocation checks for [OffsetSurface.framedInto] and [OffsetSurface.followed]: scalar framing must allocate
 * zero bytes per steady-state call, and foot settling must allocate only for the returned result rather than per Newton
 * step, independent of unrelated spans on the base spline.
 */
@Alone
class OffsetSurfaceFramedAllocJvmTest {
    private val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBytes(): Long = threadBean.getThreadAllocatedBytes(Thread.currentThread().id)

    private fun wave(spans: Int): OffsetSurface {
        val uKnots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val vKnots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val rows = uKnots.size - 4
        val cols = vKnots.size - 4
        val net = List(rows) { i ->
            val x = i.toDouble() * 4.0 / (rows - 1)
            List(cols) { j ->
                val y = j.toDouble() * 2.0 / (cols - 1)
                Vec3(x, y, 0.15 * sin(x * 1.3) * cos(y * 1.1))
            }
        }
        return OffsetSurface(BSplineSurface(3, 3, uKnots, vKnots, net), 0.35)
    }

    @Test
    fun framedAllocatesZeroBytesAcross10And1000Spans() {
        forgetLately()
        val small = wave(spans = 10)
        val large = wave(spans = 1_000)
        val buf = DoubleArray(Framed.SIZE)
        val us = DoubleArray(16) { 0.1 + it * 0.05 }
        val vs = DoubleArray(16) { 0.15 + it * 0.045 }

        // Warm up caches and JIT (past tiered C2 compilation threshold).
        repeat(800) {
            for (i in us.indices) {
                small.framed(us[i], vs[i], buf)
                large.framed(us[i], vs[i], buf)
            }
        }

        val beforeSmallFramed = allocatedBytes()
        var sum = 0.0
        repeat(40) {
            for (i in us.indices) {
                small.framed(us[i], vs[i], buf)
                sum += buf[Framed.POINT]
            }
        }
        val smallFramedBytes = allocatedBytes() - beforeSmallFramed

        val beforeLargeFramed = allocatedBytes()
        repeat(40) {
            for (i in us.indices) {
                large.framed(us[i], vs[i], buf)
                sum += buf[Framed.POINT]
            }
        }
        val largeFramedBytes = allocatedBytes() - beforeLargeFramed
        assertTrue(sum.isFinite())
        assertEquals(0L, smallFramedBytes, "OffsetSurface.framed (10 spans) should allocate 0 B, got $smallFramedBytes")
        assertEquals(0L, largeFramedBytes, "OffsetSurface.framed (1000 spans) should allocate 0 B, got $largeFramedBytes")
    }

    @Test
    fun followedAllocationsStayBoundedAcross10And1000Spans() {
        forgetLately()
        val small = wave(spans = 10)
        val large = wave(spans = 1_000)
        val probesSmall = List(16) { i ->
            val uv = Vec2(0.2 + i * 0.04, 0.25 + (i % 4) * 0.15)
            val target = small.point(uv) + small.normal(uv) * 0.15
            Vec2(uv.x - 0.015, uv.y - 0.015) to target
        }
        val probesLarge = List(16) { i ->
            val uv = Vec2(0.2 + i * 0.04, 0.25 + (i % 4) * 0.15)
            val target = large.point(uv) + large.normal(uv) * 0.15
            Vec2(uv.x - 0.015, uv.y - 0.015) to target
        }
        repeat(200) {
            for (i in probesSmall.indices) {
                small.followed(probesSmall[i].second, probesSmall[i].first)
                large.followed(probesLarge[i].second, probesLarge[i].first)
            }
        }
        val beforeSmallFollow = allocatedBytes()
        repeat(20) {
            for (i in probesSmall.indices) small.followed(probesSmall[i].second, probesSmall[i].first)
        }
        val smallPerFollow = (allocatedBytes() - beforeSmallFollow) / (20L * probesSmall.size)

        val beforeLargeFollow = allocatedBytes()
        repeat(20) {
            for (i in probesLarge.indices) large.followed(probesLarge[i].second, probesLarge[i].first)
        }
        val largePerFollow = (allocatedBytes() - beforeLargeFollow) / (20L * probesLarge.size)

        assertTrue(smallPerFollow <= MAX_BYTES_PER_FOLLOW, "10-span followed allocated $smallPerFollow B/call")
        assertTrue(largePerFollow <= MAX_BYTES_PER_FOLLOW, "1000-span followed allocated $largePerFollow B/call")
    }

    private companion object {
        // At most two cached frames (start + settled result), zero per intermediate Newton step.
        const val MAX_BYTES_PER_FOLLOW = 1_200L
    }
}
