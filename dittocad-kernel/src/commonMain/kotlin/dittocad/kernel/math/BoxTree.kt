package dittocad.kernel.math

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Boxes in a tree, each node holding the boxes of its two halves, split across the middle of its longest side: the
 * boxes near a point or a segment are found by going down only the nodes that come near it, not by testing every box,
 * so a body of thousands of faces finds the few by a point in a few dozen tests.
 */
class BoxTree(boxes: List<Aabb>, private val ceilings: DoubleArray? = null) {
    private sealed interface Node {
        val box: Aabb

        /** The most any of the node's boxes may give [largest]: without bound where none was given. */
        val most: Double
    }

    /** A leaf of boxes [indices] names, their corners read into [corners] in the same order, least then most, number by number. */
    private class Leaf(override val box: Aabb, val indices: IntArray, override val most: Double, val corners: DoubleArray) : Node

    private class Split(override val box: Aabb, val low: Node, val high: Node) : Node {
        override val most: Double = maxOf(low.most, high.most)
    }

    /**
     * The tree holds its boxes only as its leaves' corners, not as the boxes it was given: a surface's spread of
     * points, tens of thousands to a tree, kept each point twice over and a box round it besides, and the trees of
     * many surfaces in one search filled the memory a test may take.
     */
    private val root: Node? = if (boxes.isEmpty()) null else build(boxes, IntArray(boxes.size) { it }, 0, boxes.size)

    /**
     * The node of the boxes [indices] names from [from] up to [to]. Its halves are the boxes lower and higher along its
     * longest side, parted in place about their middle one with no sort: a spread of a surface's points, thousands to a
     * tree and a tree to each surface, is built in the time it takes to read them a few times over.
     */
    private fun build(boxes: List<Aabb>, indices: IntArray, from: Int, to: Int): Node {
        if (to - from <= LEAF_SIZE) {
            val box = leafBox(boxes, indices, from, to)
            val most = ceilings?.let { given -> (from until to).maxOf { given[indices[it]] } } ?: Double.POSITIVE_INFINITY
            val held = indices.copyOfRange(from, to)
            val corners = DoubleArray(held.size * CORNER_NUMBERS)
            for (k in held.indices) {
                val (low, high) = boxes[held[k]]
                val at = k * CORNER_NUMBERS
                corners[at] = low.x
                corners[at + 1] = low.y
                corners[at + 2] = low.z
                corners[at + MOST] = high.x
                corners[at + MOST + 1] = high.y
                corners[at + MOST + 2] = high.z
            }
            return Leaf(box, held, most, corners)
        }
        // The node's box, read number by number: hundreds of thousands of a surface's points make no box at each level.
        val least = DoubleArray(3) { Double.POSITIVE_INFINITY }
        val most = DoubleArray(3) { Double.NEGATIVE_INFINITY }
        for (at in from until to) {
            val box = boxes[indices[at]]
            least[0] = minOf(least[0], box.min.x)
            least[1] = minOf(least[1], box.min.y)
            least[2] = minOf(least[2], box.min.z)
            most[0] = maxOf(most[0], box.max.x)
            most[1] = maxOf(most[1], box.max.y)
            most[2] = maxOf(most[2], box.max.z)
        }
        val size = Vec3(most[0] - least[0], most[1] - least[1], most[2] - least[2])
        val axis = when {
            size.x >= size.y && size.x >= size.z -> 0
            size.y >= size.z -> 1
            else -> 2
        }
        val half = from + (to - from) / 2
        part(boxes, indices, from to to - 1, half, axis)
        val box = Aabb(Vec3(least[0], least[1], least[2]), Vec3(most[0], most[1], most[2]))
        return Split(box, build(boxes, indices, from, half), build(boxes, indices, half, to))
    }

    /** Twice the middle of box [index] along [axis]. */
    private fun place(boxes: List<Aabb>, index: Int, axis: Int): Double = boxes[index].let {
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
    private fun part(boxes: List<Aabb>, indices: IntArray, span: Pair<Int, Int>, middle: Int, axis: Int) {
        var (low, high) = span
        while (low < high) {
            val pivot = place(boxes, indices[(low + high) ushr 1], axis)
            var (rising, falling) = low to high
            while (rising <= falling) {
                while (place(boxes, indices[rising], axis) < pivot) rising++
                while (place(boxes, indices[falling], axis) > pivot) falling--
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
    fun holding(point: Vec3, margin: Double): List<Int> =
        found({ it.contains(point, margin) }) { corners, k -> holds(corners, k, point, margin) }

    /**
     * The indices, in increasing order, of the boxes [near] holds for: it must hold for a box holding any box it holds
     * for, as "meets a plane" or "holds a point" does, so a node it fails holds none.
     */
    fun where(near: (Aabb) -> Boolean): List<Int> = found(near)

    /** The indices, in increasing order, of the boxes meeting [box] within [margin]. */
    fun overlapping(box: Aabb, margin: Double): List<Int> = found({ it.overlaps(box, margin) })

    /** The indices, in increasing order, of the boxes the segment from [origin] along unit [direction] for [length] passes within [margin] of. */
    fun meeting(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Int> =
        found({ it.meetsSegment(origin, direction, length, margin) })

    /**
     * The index of the box nearest [point] by [distance], the first of them where several are as near: what a scan of
     * every box finds, from the few leaves that come near. [distance] is never less than the distance from [point] to
     * that box, so a node farther than the nearest found yet holds none nearer.
     */
    fun nearest(point: Vec3, distance: IndexValue): Int? = nearestByGap(point) { i, _ -> distance.of(i) }

    /**
     * As [nearest], [distance] told how far [point] lies outside each box it is asked of: every box no farther than the
     * nearest found is asked, whatever order the tree is gone through in.
     */
    fun nearestByGap(point: Vec3, distance: IndexGapValue): Int? {
        var best = -1
        var bestDistance = Double.POSITIVE_INFINITY
        fun offer(leaf: Leaf, k: Int) {
            // A box farther than the nearest found yet is not asked its distance: asking may cost far more than a box.
            val boxGap = gap(leaf.corners, k * CORNER_NUMBERS, point)
            if (boxGap > bestDistance * (1 + ROUNDING)) return
            val i = leaf.indices[k]
            val d = distance.of(i, boxGap)
            if (d < bestDistance || (d == bestDistance && i < best)) {
                best = i
                bestDistance = d
            }
        }

        // Each node's gap is worked out once, by the node above, which orders its halves by them.
        fun visit(node: Node, nodeGap: Double) {
            if (nodeGap > bestDistance * (1 + ROUNDING)) return
            when (node) {
                is Leaf -> for (k in node.indices.indices) offer(node, k)
                is Split -> {
                    val (low, high) = gap(node.low.box, point) to gap(node.high.box, point)
                    if (low <= high) {
                        visit(node.low, low)
                        visit(node.high, high)
                    } else {
                        visit(node.high, high)
                        visit(node.low, low)
                    }
                }
            }
        }
        root?.let { visit(it, gap(it.box, point)) }
        return best.takeIf { it >= 0 }
    }

    /**
     * The largest [value] gives among the boxes holding [point] within [margin], or null where it gives none: no list
     * is made of them, and a search asked thousands of times over finds its few without one. Where the tree was given
     * the most each box may give, [value] gives no more than that for any, and boxes that cannot give more than one
     * already found are passed over: a wide margin over a surface that bends alike all over reads a few, not all.
     *
     * A node whose box [holds] fails for, every box in which [value] gives nothing for, is not read.
     */
    fun largest(point: Vec3, margin: Double, holds: (Aabb) -> Boolean = { true }, value: IndexValue): Double? = largestOf(
        point,
        margin,
        object : LargestOf {
            override fun holds(box: Aabb) = holds(box)

            override fun of(index: Int) = value.of(index)
        },
    ).takeUnless { it.isNaN() }

    /** As [largest], asked of [of] alone, with nothing boxed: not a number where no box gives one. */
    fun largestOf(point: Vec3, margin: Double, of: LargestOf): Double =
        root?.let { largestIn(it, point, margin, of, Double.NaN) } ?: Double.NaN

    /**
     * Whether [hit] holds for any of the boxes holding [point] within [margin], asked in turn until one does. A node is
     * passed over where [passed] holds for the most its boxes may give: none of them can be a hit.
     */
    fun any(point: Vec3, margin: Double, passed: (Double) -> Boolean, hit: (Int) -> Boolean): Boolean {
        fun anyIn(node: Node): Boolean = !passed(node.most) && node.box.contains(point, margin) &&
            when (node) {
                is Leaf -> node.indices.indices.any { k ->
                    val index = node.indices[k]
                    !passed(ceiling(index)) && holds(node.corners, k, point, margin) && hit(index)
                }
                is Split -> if (node.high.most > node.low.most) anyIn(node.high) || anyIn(node.low) else anyIn(node.low) || anyIn(node.high)
            }
        return root?.let(::anyIn) ?: false
    }

    /** The larger of [best] and the largest under [node]: a node none of whose boxes may give more than [best] is not read. */
    private fun largestIn(node: Node, point: Vec3, margin: Double, of: LargestOf, best: Double): Double {
        if (node.most <= best || !node.box.contains(point, margin) || !of.holds(node.box)) return best
        return when (node) {
            is Leaf -> {
                var most = best
                for (k in node.indices.indices) {
                    val index = node.indices[k]
                    val raises = !(ceiling(index) <= most) && holds(node.corners, k, point, margin)
                    if (raises) most = larger(most, of.of(index))
                }
                most
            }
            // The half that may give more is read first, so the other is the likelier passed over.
            is Split -> if (node.high.most > node.low.most) {
                largestIn(node.low, point, margin, of, largestIn(node.high, point, margin, of, best))
            } else {
                largestIn(node.high, point, margin, of, largestIn(node.low, point, margin, of, best))
            }
        }
    }

    /**
     * Each pair of a box of this tree and a box of [other] that overlap within [margin], handed to [found] as their
     * indices: the two trees walked together, a pair of nodes gone into only where their boxes overlap, so the work
     * grows with the boxes and the pairs found, however the boxes lie. The number of boxes tested, nodes' and leaves',
     * is returned: work, counted.
     *
     * Given [into], this tree's boxes are carried by it into [other]'s frame, each by the least box holding it placed:
     * two bodies' trees, each kept in its own frame, are walked together wherever the two are placed, and neither is
     * built again nor read whole when one moves.
     */
    fun overlapping(other: BoxTree, margin: Double, into: Transform? = null, found: IndexPair): Long {
        val (mine, theirs) = (root ?: return 0L) to (other.root ?: return 0L)
        val walk = Walk(margin, into, found)
        walk.go(mine, into?.placed(mine.box) ?: mine.box, theirs)
        return walk.tests
    }

    /** One walk of two trees together for [overlapping]: what it found handed to [found], the boxes it tested counted. */
    private inner class Walk(val margin: Double, val into: Transform?, val found: IndexPair) {
        var tests = 0L

        fun go(a: Node, placed: Aabb, b: Node) {
            tests++
            if (!placed.overlaps(b.box, margin)) return
            when {
                a is Leaf && b is Leaf -> leaves(a, b)
                // The larger of the two is parted, so both go down together and neither is gone through whole.
                b is Leaf || (a is Split && placed.diagonal() >= b.box.diagonal()) -> (a as Split).let {
                    go(it.low, place(it.low.box), b)
                    go(it.high, place(it.high.box), b)
                }
                else -> (b as Split).let {
                    go(a, placed, it.low)
                    go(a, placed, it.high)
                }
            }
        }

        private fun place(box: Aabb): Aabb = into?.placed(box) ?: box

        private fun leaves(a: Leaf, b: Leaf) {
            for (i in a.indices.indices) {
                val entry = into?.placed(boxAt(a.corners, i))
                for (j in b.indices.indices) {
                    tests++
                    val meets = entry?.overlaps(boxAt(b.corners, j), margin)
                        ?: meet(a.corners, i * CORNER_NUMBERS, b.corners, j * CORNER_NUMBERS, margin)
                    if (meets) found.of(a.indices[i], b.indices[j])
                }
            }
        }
    }

    /** Whether the boxes whose corners start at [a] in [first] and [b] in [second] overlap within [margin]: as [Aabb.overlaps], number for number. */
    private fun meet(first: DoubleArray, a: Int, second: DoubleArray, b: Int, margin: Double): Boolean =
        first[a] <= second[b + MOST] + margin &&
            second[b] <= first[a + MOST] + margin &&
            first[a + 1] <= second[b + MOST + 1] + margin &&
            second[b + 1] <= first[a + MOST + 1] + margin &&
            first[a + 2] <= second[b + MOST + 2] + margin &&
            second[b + 2] <= first[a + MOST + 2] + margin

    /** The squared length of the box's diagonal: which of two nodes is the larger. */
    private fun Aabb.diagonal(): Double = (max - min).let { it.x * it.x + it.y * it.y + it.z * it.z }

    /** The most box [index] may give [largest]: without bound where none was given. */
    private fun ceiling(index: Int): Double = ceilings?.get(index) ?: Double.POSITIVE_INFINITY

    /** The larger of [a] and [b], either not a number where it was given none. */
    private fun larger(a: Double, b: Double): Double = when {
        b.isNaN() -> a
        a.isNaN() || b > a -> b
        else -> a
    }

    /** Whether the box [k] of a leaf's [corners] holds [point] within [margin]: as [Aabb.contains], number for number. */
    private fun holds(corners: DoubleArray, k: Int, point: Vec3, margin: Double): Boolean {
        val at = k * CORNER_NUMBERS
        return point.x >= corners[at] - margin &&
            point.x <= corners[at + MOST] + margin &&
            point.y >= corners[at + 1] - margin &&
            point.y <= corners[at + MOST + 1] + margin &&
            point.z >= corners[at + 2] - margin &&
            point.z <= corners[at + MOST + 2] + margin
    }

    /** The box [k] of a leaf's [corners]. */
    private fun boxAt(corners: DoubleArray, k: Int): Aabb = (k * CORNER_NUMBERS).let { at ->
        Aabb(Vec3(corners[at], corners[at + 1], corners[at + 2]), Vec3(corners[at + MOST], corners[at + MOST + 1], corners[at + MOST + 2]))
    }

    /** How far [point] lies outside the box whose corners start at [k] in [corners]: as [gap] of the box itself, number for number. */
    private fun gap(corners: DoubleArray, k: Int, point: Vec3): Double {
        val x = maxOf(corners[k] - point.x, 0.0, point.x - corners[k + MOST])
        val y = maxOf(corners[k + 1] - point.y, 0.0, point.y - corners[k + MOST + 1])
        val z = maxOf(corners[k + 2] - point.z, 0.0, point.z - corners[k + MOST + 2])
        return sqrt(x * x + y * y + z * z)
    }

    /** How far [point] lies outside [box]: nothing inside it. */
    private fun gap(box: Aabb, point: Vec3): Double {
        val x = maxOf(box.min.x - point.x, 0.0, point.x - box.max.x)
        val y = maxOf(box.min.y - point.y, 0.0, point.y - box.max.y)
        val z = maxOf(box.min.z - point.z, 0.0, point.z - box.max.z)
        return sqrt(x * x + y * y + z * z)
    }

    /**
     * The indices, in increasing order, of the boxes [near] holds for, under nodes it holds for. Gathered as numbers and
     * sorted as numbers: a spline's nearest search asks this of its pieces millions of times in a clash search, and a
     * boxed list made and sorted each time was a share of it.
     */
    private fun found(
        near: (Aabb) -> Boolean,
        nearCorners: (DoubleArray, Int) -> Boolean = { corners, k -> near(boxAt(corners, k)) },
    ): List<Int> {
        val hits = Hits()
        fun visit(node: Node) {
            if (!near(node.box)) return
            when (node) {
                is Leaf -> for (k in node.indices.indices) if (nearCorners(node.corners, k)) hits.add(node.indices[k])
                is Split -> {
                    visit(node.low)
                    visit(node.high)
                }
            }
        }
        root?.let(::visit)
        return hits.sorted()
    }

    /** Indices gathered with no number boxed. */
    private class Hits {
        private var indices = IntArray(FIRST_HITS)
        private var count = 0

        fun add(index: Int) {
            if (count == indices.size) indices = indices.copyOf(count * 2)
            indices[count++] = index
        }

        fun sorted(): List<Int> = indices.copyOf(count).also { it.sort() }.asList()
    }

    private companion object {
        /** The most boxes a leaf holds, tested one by one. */
        const val LEAF_SIZE = 8

        /** Where a box's most corner starts among its numbers, after its least, and how many numbers both take. */
        const val MOST = 3
        const val CORNER_NUMBERS = MOST * 2

        /** How many indices a search for boxes makes room for first. */
        const val FIRST_HITS = 16

        /** The share by which a gap computed in floating point may exceed the distance it bounds. */
        const val ROUNDING = 1e-12
    }
}

/** A number for the box of an index, asked with no number boxed: not a number where the box gives none. */
fun interface IndexValue {
    fun of(index: Int): Double
}

/** What [BoxTree.largestOf] reads: whether a node's box [holds] any box worth reading, and what each box gives. */
interface LargestOf : IndexValue {
    fun holds(box: Aabb): Boolean
}

/** What [BoxTree.nearestByGap] asks of each box: a value for the box [index] names, [gap] how far its point lies outside it. */
fun interface IndexGapValue {
    fun of(index: Int, gap: Double): Double
}

/** A pair of indices, one of each of two trees' boxes, handed on with nothing boxed. */
fun interface IndexPair {
    fun of(first: Int, second: Int)
}

/**
 * The box of [boxes] at [indices] from [from] to [to], as [Aabb.union] folds them from the first, number by number:
 * a box made at each of a leaf's boxes was a fifth of what a tree's building made.
 */
private fun leafBox(boxes: List<Aabb>, indices: IntArray, from: Int, to: Int): Aabb {
    val first = boxes[indices[from]]
    var lx = first.min.x
    var ly = first.min.y
    var lz = first.min.z
    var hx = first.max.x
    var hy = first.max.y
    var hz = first.max.z
    for (at in from + 1 until to) {
        val (low, high) = boxes[indices[at]]
        lx = min(min(lx, low.x), high.x)
        ly = min(min(ly, low.y), high.y)
        lz = min(min(lz, low.z), high.z)
        hx = max(max(hx, low.x), high.x)
        hy = max(max(hy, low.y), high.y)
        hz = max(max(hz, low.z), high.z)
    }
    return Aabb(Vec3(lx, ly, lz), Vec3(hx, hy, hz))
}
