package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Box-tree meet checks in [Sides] run millions of times inside tracing and Booleans. Zero-allocation primitive paths
 * avoid intermediate lists per call.
 */
@Alone
class SurfacesAndGeometryAllocJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun bytesEach(calls: Int, run: () -> Unit): Long {
        repeat(WARMUP) { run() }
        val before = threads.currentThreadAllocatedBytes
        run()
        return (threads.currentThreadAllocatedBytes - before) / calls
    }

    @Test
    fun mayMeetAllocatesNothing() {
        val knots = List(4) { 0.0 } + List(12) { it + 1.0 } + List(4) { 13.0 }
        val net = List(16) { i -> List(16) { j -> Vec3(i.toDouble(), j.toDouble(), 0.3 * sin(i * 0.5) * cos(j * 0.5)) } }
        val spline = BSplineSurface(3, 3, knots, knots, net)
        val offset = OffsetSurface(spline, 0.5)
        val box = Aabb(Vec3(5.0, 5.0, -0.5), Vec3(6.0, 6.0, 0.5))
        // Warm pieceTree before measuring per-query allocation.
        spline.mayMeet(box, 0.01)
        val splineMeetBytes = bytesEach(ASKED) {
            repeat(ASKED) { if (spline.mayMeet(box, 0.01)) sink += 1.0 }
        }
        val offsetMeetBytes = bytesEach(ASKED) {
            repeat(ASKED) { if (offset.mayMeet(box, 0.01)) sink += 1.0 }
        }
        assertTrue(splineMeetBytes == 0L, "$splineMeetBytes B/call in BSplineSurface.mayMeet")
        assertTrue(offsetMeetBytes == 0L, "$offsetMeetBytes B/call in OffsetSurface.mayMeet")
    }

    private var sink = 0.0

    private companion object {
        const val ASKED = 20_000
        const val WARMUP = 30
    }
}
