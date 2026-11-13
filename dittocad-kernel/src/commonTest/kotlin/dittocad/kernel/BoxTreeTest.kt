package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** A tree of boxes finds exactly the boxes testing each one would, in the same order, and the nearest a scan would. */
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

    /** Points as boxes, many of them repeated, as a B-spline's seeds can be: the first nearest is the one a scan finds (335). */
    @Test
    fun theNearestPointIsTheFirstAScanFinds() {
        listOf(0, 1, 8, 9, 2000).forEach { count ->
            val distinct = List(maxOf(1, count / 3)) { point(100.0) }
            val points = List(count) { distinct[random.nextInt(distinct.size)] }
            val tree = BoxTree(points.map { Aabb(it, it) })
            repeat(300) {
                val at = if (it % 4 == 0 && count > 0) points[random.nextInt(count)] else point(130.0)
                val scan = points.indices.minByOrNull { i -> points[i].distanceTo(at) }
                assertEquals(scan, tree.nearest(at) { i -> points[i].distanceTo(at) }, "the point nearest $at")
            }
        }
    }

    /** A surface's bend near a point is asked for at every step along a curve: only the boxes near the point are asked theirs. */
    @Test
    fun theLargestNearAPointIsTheOneAScanFindsAndOnlyTheBoxesNearAreAsked() {
        listOf(0, 1, 8, 9, 2000).forEach { count ->
            val points = List(count) { point(100.0) }
            val sizes = List(count) { random.nextDouble() }
            val tree = BoxTree(points.map { Aabb(it, it) })
            repeat(300) {
                val at = point(110.0)
                val margin = random.nextDouble(0.0, 30.0)
                val near = points.indices.filter { Aabb(points[it], points[it]).contains(at, margin) }
                val asked = ArrayList<Int>()
                val found = tree.largest(at, margin) { index -> (if (index % 3 != 0) sizes[index] else Double.NaN).also { asked += index } }
                assertEquals(near.filter { it % 3 != 0 }.maxOfOrNull { sizes[it] }, found, "the largest near $at")
                assertEquals(near, asked.sorted(), "the boxes asked near $at")
            }
        }
    }
}
