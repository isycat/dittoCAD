package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.nearest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    /**
     * With the most each box may give, a wide reach over thousands of points reads a few: the halves that may give
     * the most are read first and every box that cannot give more than one found is passed over (a pull's range on a
     * file's B-spline body asked the bend of all its points at every step of every trace). The largest is still the
     * one a scan finds.
     */
    @Test
    fun aWideReachWithCeilingsAsksAFewBoxes() {
        val count = 2000
        val points = List(count) { point(100.0) }
        val sizes = DoubleArray(count) { random.nextDouble() }
        val tree = BoxTree(points.map { Aabb(it, it) }, sizes)
        val asked = (0 until 300).sumOf {
            val at = point(50.0)
            val margin = random.nextDouble(100.0, 300.0)
            val near = points.indices.filter { Aabb(points[it], points[it]).contains(at, margin) }
            var calls = 0
            val found = tree.largest(at, margin) { index -> (if (index % 3 != 0) sizes[index] else Double.NaN).also { calls++ } }
            assertEquals(near.filter { it % 3 != 0 }.maxOfOrNull { sizes[it] }, found, "the largest near $at")
            calls
        }
        assertTrue(asked <= WIDE_ASKED * 300, "a wide reach asked ${asked / 300.0} boxes on average of $count")
    }

    /**
     * Points that do not count, as a surface's points nearer where its net closes than any within reach, are passed
     * over a node at a time where the node's box says none of its points count: the largest is the one a scan finds,
     * and the points with the largest sizes, packed round where they do not count, are not asked one by one.
     */
    @Test
    fun nodesWhosePointsDoNotCountAreNotRead() {
        val count = 2000
        // Half packed close round the origin, as a surface's points crowd where its net closes to a point.
        val points = List(count) { point(if (it % 2 == 0) 5.0 else 100.0) }
        val sizes = DoubleArray(count) { 1.0 / (points[it].length + 1e-3) }
        val tree = BoxTree(points.map { Aabb(it, it) }, sizes)
        val asked = (0 until 300).map {
            val at = point(50.0)
            val margin = random.nextDouble(60.0, 120.0)
            val clear = random.nextDouble(20.0, 60.0)
            val counts = { p: Vec3 -> p.distanceTo(at) <= margin && p.length >= clear }
            val holds = { box: Aabb ->
                val far = Vec3(maxOf(-box.min.x, box.max.x), maxOf(-box.min.y, box.max.y), maxOf(-box.min.z, box.max.z))
                val gap = Vec3(
                    maxOf(box.min.x - at.x, 0.0, at.x - box.max.x),
                    maxOf(box.min.y - at.y, 0.0, at.y - box.max.y),
                    maxOf(box.min.z - at.z, 0.0, at.z - box.max.z),
                )
                far.length >= clear && gap.length <= margin
            }
            val calls = intArrayOf(0, 0)
            val read = { at: Int -> { index: Int -> calls[at]++.let { if (counts(points[index])) sizes[index] else Double.NaN } } }
            val found = tree.largest(at, margin, holds, read(0))
            assertEquals(points.indices.filter { counts(points[it]) }.maxOfOrNull { sizes[it] }, found, "the largest near $at")
            assertEquals(found, tree.largest(at, margin, value = read(1)), "the largest near $at, every node read")
            calls[0] to calls[1]
        }.let { all -> all.sumOf { it.first } to all.sumOf { it.second } }
        assertTrue(
            asked.first * PASSED_OVER <= asked.second,
            "points that do not count asked ${asked.first / 300.0} boxes on average, ${asked.second / 300.0} read",
        )
    }

    /** Whether any box near a point is a hit is what a scan says, nodes that cannot hold one passed over. */
    @Test
    fun anyNearAPointIsWhatAScanSays() {
        listOf(0, 1, 8, 9, 2000).forEach { count ->
            val points = List(count) { point(100.0) }
            val sizes = DoubleArray(count) { random.nextDouble() }
            val tree = BoxTree(points.map { Aabb(it, it) }, sizes)
            repeat(300) {
                val at = point(110.0)
                val margin = random.nextDouble(0.0, 200.0)
                val limit = random.nextDouble()
                val near = points.indices.filter { Aabb(points[it], points[it]).contains(at, margin) }
                assertEquals(
                    near.any { it % 3 != 0 && sizes[it] > limit },
                    tree.any(at, margin, { it <= limit }) { it % 3 != 0 && sizes[it] > limit },
                    "any above $limit near $at",
                )
            }
        }
    }

    private companion object {
        // The most boxes a wide reach asks on average, of 2000: 18 before the halves were read the likelier first.
        const val WIDE_ASKED = 6

        /** How many times fewer boxes are asked where nodes whose points do not count are passed over. */
        const val PASSED_OVER = 4
    }
}
