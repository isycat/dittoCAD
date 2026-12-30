package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Isolated allocation checks for [Meeting.projectionOnSheets]: reusing the thread-local framed buffer in
 * `overParameters` and settling non-splined pairs directly in scalars keeps per-projection allocations tightly bounded
 * across 10 vs 1,000 unrelated spline spans.
 */
@Alone
class MeetingProjectionAllocJvmTest {
    private val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBytes(): Long = threadBean.getThreadAllocatedBytes(Thread.currentThread().id)

    private fun waveOffset(spans: Int): OffsetSurface {
        val uKnots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val vKnots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val rows = uKnots.size - 4
        val cols = vKnots.size - 4
        val net = List(rows) { i ->
            val x = i.toDouble() * 4.0 / (rows - 1)
            List(cols) { j ->
                val y = j.toDouble() * 2.0 / (cols - 1)
                Vec3(x, y, 0.25 * sin(x * 1.2) * cos(y * 0.9))
            }
        }
        return OffsetSurface(BSplineSurface(3, 3, uKnots, vKnots, net), 0.3)
    }

    @Test
    fun overParametersAllocationsStayBoundedAcross10And1000Spans() {
        forgetLately()
        val small = waveOffset(spans = 10)
        val large = waveOffset(spans = 1_000)
        val startUv = Vec2(0.45, 0.45)
        val smallStart = small.point(startUv)
        val largeStart = large.point(startUv)
        val cutSmall = Plane(Frame.fromZ(smallStart, Vec3(0.0, 0.0, 1.0)))
        val cutLarge = Plane(Frame.fromZ(largeStart, Vec3(0.0, 0.0, 1.0)))
        val smallMeeting = Meeting(cutSmall, small)
        val largeMeeting = Meeting(cutLarge, large)
        val smallBeside = OnSheets(smallStart, null, startUv)
        val largeBeside = OnSheets(largeStart, null, startUv)
        val dir = Vec3(1.0, 0.0, 0.0)
        val targetsSmall = Array(16) { i -> Vec3(smallStart.x + (i - 8) * 0.02, smallStart.y, smallStart.z) }
        val targetsLarge = Array(16) { i -> Vec3(largeStart.x + (i - 8) * 0.02, largeStart.y, largeStart.z) }

        repeat(80) {
            for (i in targetsSmall.indices) {
                assertNotNull(smallMeeting.projectionOnSheets(targetsSmall[i], dir, smallBeside))
                assertNotNull(largeMeeting.projectionOnSheets(targetsLarge[i], dir, largeBeside))
            }
        }

        val beforeSmall = allocatedBytes()
        repeat(40) {
            for (i in targetsSmall.indices) smallMeeting.projectionOnSheets(targetsSmall[i], dir, smallBeside)
        }
        val smallPerProj = (allocatedBytes() - beforeSmall) / (40L * targetsSmall.size)

        val beforeLarge = allocatedBytes()
        repeat(40) {
            for (i in targetsLarge.indices) largeMeeting.projectionOnSheets(targetsLarge[i], dir, largeBeside)
        }
        val largePerProj = (allocatedBytes() - beforeLarge) / (40L * targetsLarge.size)

        assertTrue(smallPerProj <= MAX_BYTES_OVER_PARAMS, "10-span overParameters allocated $smallPerProj B/call")
        assertTrue(largePerProj <= MAX_BYTES_OVER_PARAMS, "1000-span overParameters allocated $largePerProj B/call")
    }

    @Test
    fun inPlaneQuadricProjectionAllocationsStayBounded() {
        forgetLately()
        val cut = Plane(Frame.fromZ(Vec3(0.0, 0.0, 0.3), Vec3(0.0, 0.0, 1.0)))
        val cyl = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 0.0, 1.0)), 3.0)
        val quadMeeting = Meeting(cyl, cut)
        val quadBeside = OnSheets(Vec3(3.0, 0.0, 0.3))
        val quadTargets = Array(16) { i ->
            val angle = 0.2 + i * 0.05
            Vec3(3.1 * cos(angle), 3.1 * sin(angle), 0.35)
        }
        val quadDir = Vec3(0.0, 1.0, 0.0)
        repeat(100) {
            for (i in quadTargets.indices) assertNotNull(quadMeeting.projectionOnSheets(quadTargets[i], quadDir, quadBeside))
        }
        val beforeQuad = allocatedBytes()
        repeat(40) {
            for (i in quadTargets.indices) quadMeeting.projectionOnSheets(quadTargets[i], quadDir, quadBeside)
        }
        val quadPerProj = (allocatedBytes() - beforeQuad) / (40L * quadTargets.size)
        assertTrue(quadPerProj <= MAX_BYTES_IN_PLANE, "in-plane quadric projection allocated $quadPerProj B/call")
    }

    private companion object {
        const val MAX_BYTES_OVER_PARAMS = 1_024L
        const val MAX_BYTES_IN_PLANE = 512L
    }
}
