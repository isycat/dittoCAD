package dittocad.kernel.math

/**
 * Boxes in a tree, each node holding the boxes of its two halves, split across the middle of its longest side: the
 * boxes near a point or a segment are found by going down only the nodes that come near it, not by testing every box,
 * so a body of thousands of faces finds the few by a point in a few dozen tests.
 */
class BoxTree(private val boxes: List<Aabb>) {
    private sealed interface Node {
        val box: Aabb
    }

    private class Leaf(override val box: Aabb, val indices: IntArray) : Node

    private class Split(override val box: Aabb, val low: Node, val high: Node) : Node

    private val root: Node? = boxes.indices.toList().takeIf { it.isNotEmpty() }?.let(::build)

    private fun build(indices: List<Int>): Node {
        val box = indices.map(boxes::get).reduce(Aabb::union)
        if (indices.size <= LEAF_SIZE) return Leaf(box, indices.toIntArray())
        val size = box.max - box.min
        val longest: (Vec3) -> Double = when {
            size.x >= size.y && size.x >= size.z -> Vec3::x
            size.y >= size.z -> Vec3::y
            else -> Vec3::z
        }
        val sorted = indices.sortedBy { longest(boxes[it].min) + longest(boxes[it].max) }
        val half = sorted.size / 2
        return Split(box, build(sorted.subList(0, half)), build(sorted.subList(half, sorted.size)))
    }

    /** The indices, in increasing order, of the boxes holding [point] within [margin]. */
    fun holding(point: Vec3, margin: Double): List<Int> = found { it.contains(point, margin) }

    /** The indices, in increasing order, of the boxes the segment from [origin] along unit [direction] for [length] passes within [margin] of. */
    fun meeting(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Int> =
        found { it.meetsSegment(origin, direction, length, margin) }

    private fun found(near: (Aabb) -> Boolean): List<Int> {
        val hits = ArrayList<Int>()
        val pending = ArrayDeque<Node>(listOfNotNull(root))
        while (pending.isNotEmpty()) {
            when (val node = pending.removeLast()) {
                is Leaf -> node.indices.filterTo(hits) { near(boxes[it]) }
                is Split -> listOf(node.low, node.high).filterTo(pending) { near(it.box) }
            }
        }
        return hits.sorted()
    }

    private companion object {
        /** The most boxes a leaf holds, tested one by one. */
        const val LEAF_SIZE = 8
    }
}
