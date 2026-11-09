package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** A tree of boxes finds exactly the boxes testing each one would, in the same order. */
class BoxTreeTest {
    private val random = Random(7)

    private fun point(scale: Double) =
        Vec3(random.nextDouble(-scale, scale), random.nextDouble(-scale, scale), random.nextDouble(-scale, scale))

    private fun box(): Aabb {
        val corner = point(100.0)
        // Flat boxes too, as a face on a plane square to an axis has.
        val size =
            Vec3(
                random.nextDouble(0.0, 20.0),
                random.nextDouble(0.0, 20.0),
                if (random.nextBoolean()) 0.0 else random.nextDouble(0.0, 20.0),
            )
        return Aabb(corner, corner + size)
    }

    @Test
    fun theBoxesNearAPointOrASegmentAreThoseTestingEachFinds() {
        listOf(0, 1, 8, 9, 300).forEach { count ->
            val boxes = List(count) { box() }
            val tree = BoxTree(boxes)
            repeat(200) {
                val at = point(110.0)
                val margin = random.nextDouble(0.0, 2.0)
                assertEquals(boxes.indices.filter { boxes[it].contains(at, margin) }, tree.holding(at, margin), "boxes holding $at")
                val direction = point(1.0).normalized()
                val length = random.nextDouble(0.0, 300.0)
                assertEquals(
                    boxes.indices.filter { boxes[it].meetsSegment(at, direction, length, margin) },
                    tree.meeting(at, direction, length, margin),
                    "boxes the segment from $at along $direction meets",
                )
            }
        }
    }
}
