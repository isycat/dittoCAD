package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.whereProjected
import dittocad.kernel.math.whereWithin
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

@Alone
class ProjectedBoxesAllocationJvmTest {
    @Test
    fun whereWithinAndWhereProjectedAvoidPerNodeAabbAllocations() {
        val items = List(1_000) { i ->
            val x = (i % 50) * 4.0
            val y = (i / 50) * 4.0
            Aabb(x, y, 0.0, x + 1.0, y + 1.0, 1.0)
        }
        val tree = BoxTree(items)
        val probe = Aabb(40.0, 40.0, 0.0, 42.0, 42.0, 1.0)
        val normal = Vec3(1.0, 1.0, 0.0).normalized()

        var sink = 0
        fun batchWithin(): Int {
            var total = 0
            repeat(CALLS) { total += tree.whereWithin(probe, 5.0).size }
            return total
        }

        fun batchProjected(): Int {
            var total = 0
            repeat(CALLS) {
                total += tree.whereProjected(normal) { x, y, z, reach ->
                    abs((x * normal.x + y * normal.y + z * normal.z) - 50.0) <= reach + 1.0
                }.size
            }
            return total
        }

        repeat(WARMUP) {
            sink += batchWithin()
            sink += batchProjected()
        }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()

        val beforeWithin = bean.getThreadAllocatedBytes(id)
        sink += batchWithin()
        val withinPerCall = (bean.getThreadAllocatedBytes(id) - beforeWithin) / CALLS

        val beforeProj = bean.getThreadAllocatedBytes(id)
        sink += batchProjected()
        val projPerCall = (bean.getThreadAllocatedBytes(id) - beforeProj) / CALLS

        assertTrue(sink > 0)
        assertTrue(withinPerCall <= MAX_WITHIN_BYTES, "Expected <= $MAX_WITHIN_BYTES B/query in whereWithin, got $withinPerCall")
        assertTrue(projPerCall <= MAX_PROJECTED_BYTES, "Expected <= $MAX_PROJECTED_BYTES B/query in whereProjected, got $projPerCall")
    }

    private companion object {
        const val WARMUP = 20
        const val CALLS = 200
        const val MAX_WITHIN_BYTES = 512L
        const val MAX_PROJECTED_BYTES = 1_536L
    }
}
