package dittocad.kernel

import dittocad.kernel.check.rimSweepWithin
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Alone
class RimSweepAllocationJvmTest {
    @Test
    fun rimSweepWithinMatchesGeometryAndAllocatesZeroBytes() {
        val frame = Frame.fromZ(Vec3(1.0, -2.0, 0.0), Vec3(0.0, 0.0, 1.0))
        val start = Cylinder(frame, 4.0)
        val end = Cylinder(frame, 6.0)
        val sweep = Aabb(-6.0, -9.0, 0.0, 8.0, 5.0, 10.0)
        val margin = 1e-4

        val insideCore = Aabb(0.0, -3.0, 1.0, 2.0, -1.0, 5.0)
        val inRing = Aabb(5.5, -2.5, 1.0, 6.5, -1.5, 5.0)
        val farOutside = Aabb(12.0, 12.0, 1.0, 14.0, 14.0, 5.0)
        val cornerOutside = Aabb(6.5, 3.5, 1.0, 7.5, 4.5, 5.0)

        assertFalse(rimSweepWithin(insideCore, sweep, start, end, margin))
        assertTrue(rimSweepWithin(inRing, sweep, start, end, margin))
        assertFalse(rimSweepWithin(farOutside, sweep, start, end, margin))
        assertFalse(rimSweepWithin(cornerOutside, sweep, start, end, margin))

        val boxes = arrayOf(insideCore, inRing, farOutside, cornerOutside)
        var sink = 0
        fun batch(): Int {
            var hits = 0
            repeat(CALLS) {
                for (i in boxes.indices) {
                    if (rimSweepWithin(boxes[i], sweep, start, end, margin)) hits++
                }
            }
            return hits
        }

        repeat(WARMUP) { sink += batch() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(id)
        sink += batch()
        val perCall = (bean.getThreadAllocatedBytes(id) - before) / (CALLS * boxes.size.toLong())
        assertTrue(sink > 0)
        assertTrue(perCall == 0L, "Expected 0 B/call in rimSweepWithin, measured $perCall B/call")
    }

    private companion object {
        const val WARMUP = 20
        const val CALLS = 2_000
    }
}
