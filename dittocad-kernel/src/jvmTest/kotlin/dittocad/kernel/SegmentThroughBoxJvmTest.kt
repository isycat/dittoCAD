package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Whether a segment passes a box, asked of every box a search's segments pass, is worked slab by slab in plain numbers:
 * it gives what the slabs folded in pairs and triples gave, and makes nothing.
 */
@Alone
class SegmentThroughBoxJvmTest {
    private val random = Random(7)
    private val boxes = List(COUNT) {
        val low = Vec3(random.nextDouble(-5.0, 5.0), random.nextDouble(-5.0, 5.0), random.nextDouble(-5.0, 5.0))
        Aabb(low, low + Vec3(random.nextDouble(0.0, 3.0), random.nextDouble(0.0, 3.0), random.nextDouble(0.0, 3.0)))
    }

    // Segments in every way, some along an axis, so that a slab runs along them.
    private val segments = List(COUNT) {
        val way = Vec3(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0)).let { v ->
            when (it % 4) {
                0 -> Vec3(v.x, 0.0, 0.0)
                1 -> Vec3(v.x, v.y, 0.0)
                else -> v
            }
        }
        Vec3(random.nextDouble(-8.0, 8.0), random.nextDouble(-8.0, 8.0), random.nextDouble(-8.0, 8.0)) to way.normalized()
    }

    // The slabs folded as they were.
    private fun folded(box: Aabb, origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean {
        val slabs = listOf(
            Triple(origin.x, direction.x, box.min.x to box.max.x),
            Triple(origin.y, direction.y, box.min.y to box.max.y),
            Triple(origin.z, direction.z, box.min.z to box.max.z),
        )
        val (near, far) = slabs.fold(0.0 to length) { (near, far), (from, along, slab) ->
            val (low, high) = slab.first - margin to slab.second + margin
            when {
                along != 0.0 -> {
                    val (a, b) = (low - from) / along to (high - from) / along
                    max(near, minOf(a, b)) to min(far, maxOf(a, b))
                }
                from in low..high -> near to far
                else -> 1.0 to 0.0
            }
        }
        return near <= far
    }

    @Test
    fun aSegmentMeetsTheBoxesTheSlabsFoldedSaid() {
        var met = 0
        for (box in boxes) {
            for ((origin, direction) in segments) {
                val expected = folded(box, origin, direction, LENGTH, MARGIN)
                assertEquals(expected, box.meetsSegment(origin, direction, LENGTH, MARGIN), "$box, $origin along $direction")
                if (expected) met++
            }
        }
        assertTrue(met in 1 until COUNT * COUNT, "some segments meet some boxes, $met")
    }

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).getThreadAllocatedBytes(Thread.currentThread().id)

    private fun meetings(): Int = boxes.sumOf { box -> segments.count { (o, d) -> box.meetsSegment(o, d, LENGTH, MARGIN) } }

    @Test
    fun askingMakesNothing() {
        repeat(ROUNDS) { meetings() }
        val before = allocated()
        meetings()
        val each = (allocated() - before).toDouble() / (COUNT * COUNT)
        assertTrue(each < 1.0, "$each bytes for each box asked")
    }

    private companion object {
        const val COUNT = 200
        const val ROUNDS = 50
        const val LENGTH = 6.0
        const val MARGIN = 0.01
    }
}
