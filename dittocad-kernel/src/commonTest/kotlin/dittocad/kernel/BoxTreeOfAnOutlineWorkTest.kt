package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Trees of boxes that lie in an order of their own, as the pieces of a face's outline do, which run out to its far end
 * and back: the furthest is the middle one of the list. Building one goes through its boxes a few times a level.
 */
class BoxTreeOfAnOutlineWorkTest {
    private fun box(x: Double) = Aabb(Vec3(x, 0.0, 0.0), Vec3(x + 1.0, 1.0, 1.0))

    /** How many boxes a tree of [boxes] goes through at each of its levels, as a share of them. */
    private fun passes(boxes: List<Aabb>): Double {
        val before = BoxTreeWork.parted
        val tree = BoxTree(boxes)
        val levels = generateSequence(boxes.size) { it / 2 }.takeWhile { it > tree.leafSize }.count()
        return (BoxTreeWork.parted - before).toDouble() / boxes.size / levels
    }

    @Test
    fun aTreeOfAnOutlineIsBuiltInAFewPassesALevel() {
        val outAndBack = List(PIECES) { box(minOf(it, PIECES - it).toDouble()) }
        val inAndOut = List(PIECES) { box(-minOf(it, PIECES - it).toDouble()) }
        val oneWay = List(PIECES) { box(it.toDouble()) }
        val twice = List(PIECES) { at -> (at % (PIECES / 2)).let { box(minOf(it, PIECES / 2 - it).toDouble()) } }
        val orders = mapOf("out and back" to outAndBack, "in and out" to inAndOut, "one way" to oneWay, "twice round" to twice)
        orders.forEach { (name, boxes) ->
            val passes = passes(boxes)
            assertTrue(passes < PASSES, "$name: $passes passes a level")
        }
    }

    @Test
    fun theTreeOfAnOutlineFindsWhatEachOfItsBoxesHolds() {
        val boxes = List(PIECES) { box(minOf(it, PIECES - it).toDouble()) }
        val tree = BoxTree(boxes)
        listOf(0.5, PIECES / 8 + 0.5, PIECES / 2 + 0.5).map { Vec3(it, 0.5, 0.5) }.forEach { point ->
            assertEquals(boxes.indices.filter { boxes[it].contains(point, 0.0) }, tree.holding(point, 0.0))
        }
    }

    private companion object {
        const val PIECES = 4096

        /** Hoare's selection of a middle goes through 3.4 times the boxes on average, whatever their order. */
        const val PASSES = 6.0
    }
}
