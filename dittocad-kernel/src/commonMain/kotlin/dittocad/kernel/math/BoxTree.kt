package dittocad.kernel.math

import kotlin.math.sqrt

/**
 * Boxes in a tree, each node holding the boxes of its two halves, split across the middle of its longest side: the
 * boxes near a point or a segment are found by going down only the nodes that come near it, not by testing every box,
 * so a body of thousands of faces finds the few by a point in a few dozen tests.
 */
class BoxTree(private val boxes: List<Aabb>, private val ceilings: DoubleArray? = null) {
    private sealed interface Node {
        val box: Aabb

        /** The most any of the node's boxes may give [largest]: without bound where none was given. */
        val most: Double
    }

    private class Leaf(override val box: Aabb, val indices: IntArray, override val most: Double) : Node

    private class Split(override val box: Aabb, val low: Node, val high: Node) : Node {
        override val most: Double = maxOf(low.most, high.most)
    }

    private val root: Node? = if (boxes.isEmpty()) null else build(IntArray(boxes.size) { it }, 0, boxes.size)

    /**
     * The node of the boxes [indices] names from [from] up to [to]. Its halves are the boxes lower and higher along its
     * longest side, parted in place about their middle one with no sort: a spread of a surface's points, thousands to a
     * tree and a tree to each surface, is built in the time it takes to read them a few times over.
     */
    private fun build(indices: IntArray, from: Int, to: Int): Node {
        val box = (from + 1 until to).fold(boxes[indices[from]]) { all, at -> all.union(boxes[indices[at]]) }
        if (to - from <= LEAF_SIZE) {
            val most = ceilings?.let { given -> (from until to).maxOf { given[indices[it]] } } ?: Double.POSITIVE_INFINITY
            return Leaf(box, indices.copyOfRange(from, to), most)
        }
        val size = box.max - box.min
        val axis = when {
            size.x >= size.y && size.x >= size.z -> 0
            size.y >= size.z -> 1
            else -> 2
        }
        val half = from + (to - from) / 2
        part(indices, from to to - 1, half, axis)
        return Split(box, build(indices, from, half), build(indices, half, to))
    }

    /** Twice the middle of box [index] along [axis]. */
    private fun place(index: Int, axis: Int): Double = boxes[index].let {
        when (axis) {
            0 -> it.min.x + it.max.x
            1 -> it.min.y + it.max.y
            else -> it.min.z + it.max.z
        }
    }

    /**
     * Orders [indices] within [span], both ends counted, so that none before place [middle] lies higher along [axis]
     * than any from it on (Hoare's selection): each pass parts a stretch about one of its boxes and goes on into the
     * side that holds the middle.
     */
    private fun part(indices: IntArray, span: Pair<Int, Int>, middle: Int, axis: Int) {
        var (low, high) = span
        while (low < high) {
            val pivot = place(indices[(low + high) ushr 1], axis)
            var (rising, falling) = low to high
            while (rising <= falling) {
                while (place(indices[rising], axis) < pivot) rising++
                while (place(indices[falling], axis) > pivot) falling--
                if (rising <= falling) {
                    indices[rising] = indices[falling].also { indices[falling] = indices[rising] }
                    rising++
                    falling--
                }
            }
            when {
                middle <= falling -> high = falling
                middle >= rising -> low = rising
                else -> return
            }
        }
    }

    /** The indices, in increasing order, of the boxes holding [point] within [margin]. */
    fun holding(point: Vec3, margin: Double): List<Int> = found { it.contains(point, margin) }

    /** The indices, in increasing order, of the boxes the segment from [origin] along unit [direction] for [length] passes within [margin] of. */
    fun meeting(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Int> =
        found { it.meetsSegment(origin, direction, length, margin) }

    /**
     * The index of the box nearest [point] by [distance], the first of them where several are as near: what a scan of
     * every box finds, from the few leaves that come near. [distance] is never less than the distance from [point] to
     * that box, so a node farther than the nearest found yet holds none nearer.
     */
    fun nearest(point: Vec3, distance: IndexValue): Int? {
        var best = -1
        var bestDistance = Double.POSITIVE_INFINITY
        fun offer(i: Int) {
            // A box farther than the nearest found yet is not asked its distance: asking may cost far more than a box.
            if (gap(boxes[i], point) > bestDistance * (1 + ROUNDING)) return
            val d = distance.of(i)
            if (d < bestDistance || (d == bestDistance && i < best)) {
                best = i
                bestDistance = d
            }
        }
        fun visit(node: Node) {
            if (gap(node.box, point) > bestDistance * (1 + ROUNDING)) return
            when (node) {
                is Leaf -> node.indices.forEach(::offer)
                is Split -> if (gap(node.low.box, point) <= gap(node.high.box, point)) {
                    visit(node.low)
                    visit(node.high)
                } else {
                    visit(node.high)
                    visit(node.low)
                }
            }
        }
        root?.let(::visit)
        return best.takeIf { it >= 0 }
    }

    /**
     * The largest [value] gives among the boxes holding [point] within [margin], or null where it gives none: no list
     * is made of them, and a search asked thousands of times over finds its few without one. Where the tree was given
     * the most each box may give, [value] gives no more than that for any, and boxes that cannot give more than one
     * already found are passed over: a wide margin over a surface that bends alike all over reads a few, not all.
     */
    fun largest(point: Vec3, margin: Double, value: IndexValue): Double? =
        root?.let { largestIn(it, Near(point, margin, value), Double.NaN) }?.takeUnless { it.isNaN() }

    /**
     * Whether [hit] holds for any of the boxes holding [point] within [margin], asked in turn until one does. A node is
     * passed over where [passed] holds for the most its boxes may give: none of them can be a hit.
     */
    fun any(point: Vec3, margin: Double, passed: (Double) -> Boolean, hit: (Int) -> Boolean): Boolean {
        fun anyIn(node: Node): Boolean = !passed(node.most) && node.box.contains(point, margin) &&
            when (node) {
                is Leaf -> node.indices.any { !passed(ceiling(it)) && boxes[it].contains(point, margin) && hit(it) }
                is Split -> if (node.high.most > node.low.most) anyIn(node.high) || anyIn(node.low) else anyIn(node.low) || anyIn(node.high)
            }
        return root?.let(::anyIn) ?: false
    }

    private class Near(val point: Vec3, val margin: Double, val value: IndexValue)

    /** The larger of [best] and the largest under [node]: a node none of whose boxes may give more than [best] is not read. */
    private fun largestIn(node: Node, near: Near, best: Double): Double {
        if (node.most <= best || !node.box.contains(near.point, near.margin)) return best
        return when (node) {
            is Leaf -> {
                var most = best
                for (index in node.indices) {
                    val raises = !(ceiling(index) <= most) && boxes[index].contains(near.point, near.margin)
                    if (raises) most = larger(most, near.value.of(index))
                }
                most
            }
            // The half that may give more is read first, so the other is the likelier passed over.
            is Split -> if (node.high.most > node.low.most) {
                largestIn(node.low, near, largestIn(node.high, near, best))
            } else {
                largestIn(node.high, near, largestIn(node.low, near, best))
            }
        }
    }

    /** The most box [index] may give [largest]: without bound where none was given. */
    private fun ceiling(index: Int): Double = ceilings?.get(index) ?: Double.POSITIVE_INFINITY

    /** The larger of [a] and [b], either not a number where it was given none. */
    private fun larger(a: Double, b: Double): Double = when {
        b.isNaN() -> a
        a.isNaN() || b > a -> b
        else -> a
    }

    /** How far [point] lies outside [box]: nothing inside it. */
    private fun gap(box: Aabb, point: Vec3): Double {
        val x = maxOf(box.min.x - point.x, 0.0, point.x - box.max.x)
        val y = maxOf(box.min.y - point.y, 0.0, point.y - box.max.y)
        val z = maxOf(box.min.z - point.z, 0.0, point.z - box.max.z)
        return sqrt(x * x + y * y + z * z)
    }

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

        /** The share by which a gap computed in floating point may exceed the distance it bounds. */
        const val ROUNDING = 1e-12
    }
}

/** A number for the box of an index, asked with no number boxed: not a number where the box gives none. */
fun interface IndexValue {
    fun of(index: Int): Double
}
