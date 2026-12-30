package dittocad.kernel.math

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Boxes in a tree, each node holding the boxes of its two halves, split across the middle of its longest side: the
 * boxes near a point or a segment are found by going down only the nodes that come near it, not by testing every box,
 * so a body of thousands of faces finds the few by a point in a few dozen tests. Nodes and leaf boxes are kept in flat
 * arrays of numbers, never an object a node.
 */
class BoxTree private constructor(internal val count: Int, private val ceilings: DoubleArray?, built: BuiltTree) {
    /** [boxes] in a tree at double precision, each optionally bounded above by [ceilings] for [largest] and [any]. */
    constructor(boxes: List<Aabb>, ceilings: DoubleArray? = null) : this(
        boxes.size,
        ceilings,
        buildDoubleTree(boxes, ceilings),
    )

    internal constructor(lows: DoubleArray, highs: DoubleArray) : this(
        lows.size / MOST,
        ceilings = null,
        buildFloatTree(lows, highs),
    )

    internal val leafSize: Int get() = LEAF_SIZE
    internal val nodeCount: Int = built.nodeCount

    // Each node's box (least then most, six numbers each) and each item's box in tree order: exact doubles for kernel
    // queries, or outward-rounded single-precision floats where the caller measures exact geometry on each hit.
    internal val nodeBounds: DoubleArray? = built.bounds.nodeBounds
    internal val nodeFloatBounds: FloatArray? = built.bounds.nodeFloatBounds
    internal val itemBounds: DoubleArray? = built.bounds.itemBounds
    internal val itemFloatBounds: FloatArray? = built.bounds.itemFloatBounds

    // The most any box under a node may give [largest]: kept only when ceilings were given.
    private val nodeMost: DoubleArray? = built.nodeMost

    // Items in tree order, each node's first item, and its right child (0 where it is a leaf; its left child is node + 1).
    internal val order: PackedInts = built.index.order
    internal val firsts: PackedInts = built.index.firsts
    internal val seconds: PackedInts = built.index.seconds

    init {
        BoxTreeWork.boxes += count
    }

    /** Whether [node] is a leaf: root is 0, so no child is 0. */
    private fun isLeaf(node: Int): Boolean = seconds[node] == 0

    /** The most any box under [node] may give [largest]: without bound where none was given. */
    private fun mostOf(node: Int): Double = nodeMost?.get(node) ?: Double.POSITIVE_INFINITY

    /** The squared length of [node]'s box's diagonal: which of two nodes is the larger. */
    private fun nodeDiagonal(node: Int): Double {
        val x = nodeAt(node, MOST) - nodeAt(node, 0)
        val y = nodeAt(node, MOST + 1) - nodeAt(node, 1)
        val z = nodeAt(node, MOST + 2) - nodeAt(node, 2)
        return x * x + y * y + z * z
    }

    /** Writes [node]'s six box coordinates into [out] at [at]. */
    private fun copyNode(node: Int, out: DoubleArray, at: Int) {
        val from = node * CORNER_NUMBERS
        val doubles = nodeBounds
        if (doubles != null) {
            doubles.copyInto(out, at, from, from + CORNER_NUMBERS)
        } else {
            val f = checkNotNull(nodeFloatBounds)
            for (k in 0 until CORNER_NUMBERS) out[at + k] = f[from + k].toDouble()
        }
    }

    /** Writes item [item]'s six box coordinates into [out] at [at]. */
    private fun copyItem(item: Int, out: DoubleArray, at: Int) {
        val from = item * CORNER_NUMBERS
        val doubles = itemBounds
        if (doubles != null) {
            doubles.copyInto(out, at, from, from + CORNER_NUMBERS)
        } else {
            val f = checkNotNull(itemFloatBounds)
            for (k in 0 until CORNER_NUMBERS) out[at + k] = f[from + k].toDouble()
        }
    }

    /** The indices, in increasing order, of the boxes holding [point] within [margin]. */
    fun holding(point: Vec3, margin: Double): List<Int> {
        if (count == 0) return emptyList()
        val hits = Hits()
        visitHolding(0, point, margin, hits)
        return hits.sorted()
    }

    /**
     * The indices, in increasing order, of the boxes [near] holds for: it must hold for a box holding any box it holds
     * for, as "meets a plane" or "holds a point" does, so a node it fails holds none.
     */
    fun where(near: (Aabb) -> Boolean): List<Int> = wherePacked { node, index ->
        near(if (node) nodeBox(index) else itemBox(index))
    }

    /** The indices, in increasing order, of the boxes meeting [box] within [margin]. */
    fun overlapping(box: Aabb, margin: Double): List<Int> {
        if (count == 0) return emptyList()
        val hits = Hits()
        visitOverlapping(0, box, margin, hits)
        return hits.sorted()
    }

    /** The indices, in increasing order, of the boxes the segment from [origin] along unit [direction] for [length] passes within [margin] of. */
    fun meeting(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Int> {
        if (count == 0) return emptyList()
        val hits = Hits()
        SegmentSearch(origin, direction, length, margin).collect(0, hits)
        return hits.sorted()
    }

    /**
     * How many of the boxes the segment from [origin] along unit [direction] for [length] meets hold an index [counted]
     * holds for: as [meeting] with no margin, counted as found, no list or box made. A point asked whether it lies inside
     * a mesh, a ray up from it, made a box at every leaf the ray passed and a list of what it met.
     */
    fun countMeeting(origin: Vec3, direction: Vec3, length: Double, counted: IndexTest): Int =
        if (count == 0) 0 else SegmentSearch(origin, direction, length, 0.0).countIn(0, counted)

    /** Segment slab test against nodes and leaves, with no [Aabb] made. */
    private inner class SegmentSearch(
        private val origin: Vec3,
        private val direction: Vec3,
        private val length: Double,
        private val margin: Double,
    ) {
        fun collect(node: Int, hits: Hits) {
            if (!meets(fromNode = true, index = node)) return
            if (isLeaf(node)) {
                for (k in firsts[node] until leafEnd(node)) if (meets(fromNode = false, index = k)) hits.add(order[k])
            } else {
                collect(node + 1, hits)
                collect(seconds[node], hits)
            }
        }

        fun countIn(node: Int, counted: IndexTest): Int {
            if (!meets(fromNode = true, index = node)) return 0
            if (!isLeaf(node)) return countIn(node + 1, counted) + countIn(seconds[node], counted)
            var found = 0
            for (k in firsts[node] until leafEnd(node)) if (meets(fromNode = false, index = k) && counted.of(order[k])) found++
            return found
        }

        private fun meets(fromNode: Boolean, index: Int): Boolean {
            val at = index * CORNER_NUMBERS
            val doubles = if (fromNode) nodeBounds else itemBounds
            val lx: Double
            val ly: Double
            val lz: Double
            val hx: Double
            val hy: Double
            val hz: Double
            if (doubles != null) {
                lx = doubles[at] - margin
                ly = doubles[at + 1] - margin
                lz = doubles[at + 2] - margin
                hx = doubles[at + MOST] + margin
                hy = doubles[at + MOST + 1] + margin
                hz = doubles[at + MOST + 2] + margin
            } else {
                val f = checkNotNull(if (fromNode) nodeFloatBounds else itemFloatBounds)
                lx = f[at].toDouble() - margin
                ly = f[at + 1].toDouble() - margin
                lz = f[at + 2].toDouble() - margin
                hx = f[at + MOST].toDouble() + margin
                hy = f[at + MOST + 1].toDouble() + margin
                hz = f[at + MOST + 2].toDouble() + margin
            }
            val outside = (direction.x == 0.0 && origin.x !in lx..hx) || (direction.y == 0.0 && origin.y !in ly..hy) ||
                (direction.z == 0.0 && origin.z !in lz..hz)
            if (outside) return false
            val near = max(
                max(max(0.0, slab(origin.x, direction.x, lx, hx, true)), slab(origin.y, direction.y, ly, hy, true)),
                slab(origin.z, direction.z, lz, hz, true),
            )
            val far = min(
                min(min(length, slab(origin.x, direction.x, lx, hx, false)), slab(origin.y, direction.y, ly, hy, false)),
                slab(origin.z, direction.z, lz, hz, false),
            )
            return near <= far
        }
    }

    /**
     * As [nearest], [distance] told how far [point] lies outside each box it is asked of: every box no farther than the
     * nearest found is asked, whatever order the tree is gone through in.
     */
    fun nearestByGap(point: Vec3, distance: IndexGapValue): Int? {
        if (count == 0) return null
        val search = NearestSearch(point, distance)
        search.visit(0, nodeGapSq(0, point))
        return search.best.takeIf { it >= 0 }
    }

    private inner class NearestSearch(private val point: Vec3, private val distance: IndexGapValue) {
        var best = -1
        private var bestDistance = Double.POSITIVE_INFINITY
        private var limitSq = Double.POSITIVE_INFINITY

        fun visit(node: Int, nodeGapSq: Double) {
            if (nodeGapSq > limitSq) return
            if (isLeaf(node)) {
                for (k in firsts[node] until leafEnd(node)) offer(k)
            } else {
                val lowNode = node + 1
                val highNode = seconds[node]
                val low = nodeGapSq(lowNode, point)
                val high = nodeGapSq(highNode, point)
                if (low <= high) {
                    visit(lowNode, low)
                    visit(highNode, high)
                } else {
                    visit(highNode, high)
                    visit(lowNode, low)
                }
            }
        }

        private fun offer(k: Int) {
            val boxGapSq = itemGapSq(k, point)
            if (boxGapSq > limitSq) return
            val i = order[k]
            val d = distance.of(i, sqrt(boxGapSq))
            if (d < bestDistance || (d == bestDistance && i < best)) {
                best = i
                bestDistance = d
                val limit = d * (1 + ROUNDING)
                limitSq = limit * limit
            }
        }
    }

    /**
     * The largest [value] gives among the boxes holding [point] within [margin], or null where it gives none: no list
     * is made of them, and a search asked thousands of times over finds its few without one. Where the tree was given
     * the most each box may give, [value] gives no more than that for any, and boxes that cannot give more than one
     * already found are passed over: a wide margin over a surface that bends alike all over reads a few, not all.
     *
     * A node whose box [holds] fails for, every box in which [value] gives nothing for, is not read.
     */
    fun largest(point: Vec3, margin: Double, holds: (Aabb) -> Boolean = ALWAYS, value: IndexValue): Double? = if (holds === ALWAYS) {
        if (count == 0) null else largestAll(0, point, margin, value, Double.NaN).takeUnless { it.isNaN() }
    } else {
        largestOf(
            point,
            margin,
            object : LargestOf {
                override fun holds(box: Aabb) = holds(box)

                override fun of(index: Int) = value.of(index)
            },
        ).takeUnless { it.isNaN() }
    }

    /** As [largest], asked of [of] alone, with nothing boxed: not a number where no box gives one. */
    fun largestOf(point: Vec3, margin: Double, of: LargestOf): Double =
        if (count == 0) Double.NaN else largestIn(0, point, margin, of, Double.NaN)

    /**
     * Whether [hit] holds for any of the boxes holding [point] within [margin], asked in turn until one does. A node is
     * passed over where [passed] holds for the most its boxes may give: none of them can be a hit.
     */
    fun any(point: Vec3, margin: Double, passed: ValueTest, hit: IndexTest): Boolean = count > 0 && anyIn(0, point, margin, passed, hit)

    private fun anyIn(node: Int, point: Vec3, margin: Double, passed: ValueTest, hit: IndexTest): Boolean {
        if (passed.holds(mostOf(node)) || !nodeContains(node, point, margin)) return false
        if (isLeaf(node)) return anyInLeaf(node, point, margin, passed, hit)
        val low = node + 1
        val high = seconds[node]
        return if (mostOf(high) > mostOf(low)) {
            anyIn(high, point, margin, passed, hit) || anyIn(low, point, margin, passed, hit)
        } else {
            anyIn(low, point, margin, passed, hit) || anyIn(high, point, margin, passed, hit)
        }
    }

    private fun anyInLeaf(node: Int, point: Vec3, margin: Double, passed: ValueTest, hit: IndexTest): Boolean {
        for (k in firsts[node] until leafEnd(node)) {
            val index = order[k]
            if (!passed.holds(ceiling(index)) && itemContains(k, point, margin) && hit.of(index)) return true
        }
        return false
    }

    private fun largestAll(node: Int, point: Vec3, margin: Double, value: IndexValue, best: Double): Double {
        if (mostOf(node) <= best || !nodeContains(node, point, margin)) return best
        if (isLeaf(node)) {
            var most = best
            for (k in firsts[node] until leafEnd(node)) {
                val index = order[k]
                if (!(ceiling(index) <= most) && itemContains(k, point, margin)) most = larger(most, value.of(index))
            }
            return most
        }
        val low = node + 1
        val high = seconds[node]
        return if (mostOf(high) > mostOf(low)) {
            largestAll(low, point, margin, value, largestAll(high, point, margin, value, best))
        } else {
            largestAll(high, point, margin, value, largestAll(low, point, margin, value, best))
        }
    }

    /** The larger of [best] and the largest under [node]: a node none of whose boxes may give more than [best] is not read. */
    private fun largestIn(node: Int, point: Vec3, margin: Double, of: LargestOf, best: Double): Double {
        if (mostOf(node) <= best || !nodeContains(node, point, margin) || !of.holds(nodeBox(node))) return best
        if (isLeaf(node)) {
            var most = best
            for (k in firsts[node] until leafEnd(node)) {
                val index = order[k]
                if (!(ceiling(index) <= most) && itemContains(k, point, margin)) most = larger(most, of.of(index))
            }
            return most
        }
        // The half that may give more is read first, so the other is the likelier passed over.
        val low = node + 1
        val high = seconds[node]
        return if (mostOf(high) > mostOf(low)) {
            largestIn(low, point, margin, of, largestIn(high, point, margin, of, best))
        } else {
            largestIn(high, point, margin, of, largestIn(low, point, margin, of, best))
        }
    }

    /**
     * Each pair of a box of this tree and a box of [other] that overlap within [margin], handed to [found] as their
     * indices, until [found] says no more are wanted: the two trees walked together, a pair of nodes gone into only where
     * their boxes overlap, so the work grows with the boxes and the pairs found, however the boxes lie. The number of
     * boxes tested, nodes' and leaves', is returned: work, counted.
     *
     * Given [into], this tree's boxes are carried by it into [other]'s frame, each by the least box holding it placed:
     * two bodies' trees, each kept in its own frame, are walked together wherever the two are placed, and neither is
     * built again nor read whole when one moves.
     */
    fun overlapping(other: BoxTree, margin: Double, into: Transform? = null, room: Room = Room(), found: IndexPair): Long {
        if (count == 0 || other.count == 0) return 0L
        val walk = Walk(other, margin, into, room, found)
        walk.placeNode(0, 0)
        walk.go(0, 0, 0)
        return walk.tests
    }

    /**
     * One walk of two trees together: each pair found handed to [hit], which stops the walk where it holds, the boxes
     * tested counted. This tree's boxes, placed by [into], are written as numbers into [room], one slot of six a level
     * down the walk: two meshes apart, their trees walked for each pair of parts, made a box at every node.
     */
    private inner class Walk(
        private val other: BoxTree,
        private val margin: Double,
        private val into: Transform?,
        private val room: Room,
        private val hit: IndexPair,
    ) {
        var tests = 0L
        var stopped = false
        private var placed = room.placed
        private val node = room.node
        private val box = room.box

        fun go(a: Int, slot: Int, b: Int) {
            if (stopped) return
            tests++
            val at = slot * CORNER_NUMBERS
            if (!meetsNode(placed, at, b)) return
            val aLeaf = isLeaf(a)
            val bLeaf = other.isLeaf(b)
            when {
                aLeaf && bLeaf -> leaves(a, slot + 1, b)
                // The larger of the two is parted, so both go down together and neither is gone through whole.
                bLeaf || (!aLeaf && diagonal(placed, at) >= other.nodeDiagonal(b)) -> {
                    placeNode(a + 1, slot + 1)
                    go(a + 1, slot + 1, b)
                    val high = seconds[a]
                    placeNode(high, slot + 1)
                    go(high, slot + 1, b)
                }
                else -> {
                    go(a, slot, b + 1)
                    go(a, slot, other.seconds[b])
                }
            }
        }

        fun placeNode(a: Int, slot: Int) {
            copyNode(a, node, 0)
            placeFrom(node, slot)
        }

        private fun placeItem(item: Int, slot: Int) {
            copyItem(item, node, 0)
            placeFrom(node, slot)
        }

        private fun placeFrom(source: DoubleArray, slot: Int) {
            val at = slot * CORNER_NUMBERS
            if (at + CORNER_NUMBERS > placed.size) {
                placed = placed.copyOf(max(placed.size * 2, at + CORNER_NUMBERS))
                room.placed = placed
            }
            val move = into
            if (move == null) {
                source.copyInto(placed, at, 0, CORNER_NUMBERS)
                return
            }
            // As [Transform.placed]: the middle carried, and the half sides spread by the rows' sizes.
            for (k in 0 until MOST) {
                box[k] = (source[k] + source[MOST + k]) / 2
                box[MOST + k] = (source[MOST + k] - source[k]) / 2
            }
            axis(move.row0, move.translation.x, at)
            axis(move.row1, move.translation.y, at + 1)
            axis(move.row2, move.translation.z, at + 2)
        }

        private fun axis(row: Vec3, shift: Double, at: Int) {
            val middle = row.x * box[0] + row.y * box[1] + row.z * box[2] + shift
            val reach = abs(row.x) * box[MOST] + abs(row.y) * box[MOST + 1] + abs(row.z) * box[MOST + 2]
            placed[at] = middle - reach
            placed[at + MOST] = middle + reach
        }

        private fun meetsNode(first: DoubleArray, a: Int, b: Int): Boolean = first[a] <= other.nodeAt(b, MOST) + margin &&
            other.nodeAt(b, 0) <= first[a + MOST] + margin &&
            first[a + 1] <= other.nodeAt(b, MOST + 1) + margin &&
            other.nodeAt(b, 1) <= first[a + MOST + 1] + margin &&
            first[a + 2] <= other.nodeAt(b, MOST + 2) + margin &&
            other.nodeAt(b, 2) <= first[a + MOST + 2] + margin

        private fun meetsItem(first: DoubleArray, a: Int, j: Int): Boolean = first[a] <= other.itemAt(j, MOST) + margin &&
            other.itemAt(j, 0) <= first[a + MOST] + margin &&
            first[a + 1] <= other.itemAt(j, MOST + 1) + margin &&
            other.itemAt(j, 1) <= first[a + MOST + 1] + margin &&
            first[a + 2] <= other.itemAt(j, MOST + 2) + margin &&
            other.itemAt(j, 2) <= first[a + MOST + 2] + margin

        private fun diagonal(corners: DoubleArray, a: Int): Double {
            val x = corners[a + MOST] - corners[a]
            val y = corners[a + MOST + 1] - corners[a + 1]
            val z = corners[a + MOST + 2] - corners[a + 2]
            return x * x + y * y + z * z
        }

        private fun leaves(a: Int, slot: Int, b: Int) {
            val at = slot * CORNER_NUMBERS
            val aEnd = leafEnd(a)
            val bStart = other.firsts[b]
            val bEnd = other.leafEnd(b)
            for (i in firsts[a] until aEnd) {
                placeItem(i, slot)
                for (j in bStart until bEnd) {
                    tests++
                    if (meetsItem(placed, at, j) && hit.of(order[i], other.order[j])) {
                        stopped = true
                        return
                    }
                }
            }
        }
    }

    /**
     * Where a walk of two trees together ([overlapping]) writes its numbers: kept by whoever walks trees together again
     * and again on one thread, as a search's worker does for each pair of bodies, so that no walk makes its own.
     */
    class Room {
        /** Each level's placed box, least then most, number by number. */
        internal var placed = DoubleArray(0)

        /** A node's box, least then most; and the box being placed, its middle then its half sides. */
        internal val node = DoubleArray(CORNER_NUMBERS)
        internal val box = DoubleArray(CORNER_NUMBERS)
    }

    private fun ceiling(index: Int): Double = ceilings?.get(index) ?: Double.POSITIVE_INFINITY

    private fun larger(a: Double, b: Double): Double = when {
        b.isNaN() -> a
        a.isNaN() || b > a -> b
        else -> a
    }

    private fun nodeContains(node: Int, point: Vec3, margin: Double): Boolean = point.x >= nodeAt(node, 0) - margin &&
        point.x <= nodeAt(node, MOST) + margin &&
        point.y >= nodeAt(node, 1) - margin &&
        point.y <= nodeAt(node, MOST + 1) + margin &&
        point.z >= nodeAt(node, 2) - margin &&
        point.z <= nodeAt(node, MOST + 2) + margin

    private fun itemContains(item: Int, point: Vec3, margin: Double): Boolean = point.x >= itemAt(item, 0) - margin &&
        point.x <= itemAt(item, MOST) + margin &&
        point.y >= itemAt(item, 1) - margin &&
        point.y <= itemAt(item, MOST + 1) + margin &&
        point.z >= itemAt(item, 2) - margin &&
        point.z <= itemAt(item, MOST + 2) + margin

    private fun nodeOverlaps(node: Int, box: Aabb, margin: Double): Boolean = nodeAt(node, 0) <= box.maxX + margin &&
        box.minX <= nodeAt(node, MOST) + margin &&
        nodeAt(node, 1) <= box.maxY + margin &&
        box.minY <= nodeAt(node, MOST + 1) + margin &&
        nodeAt(node, 2) <= box.maxZ + margin &&
        box.minZ <= nodeAt(node, MOST + 2) + margin

    private fun itemOverlaps(item: Int, box: Aabb, margin: Double): Boolean = itemAt(item, 0) <= box.maxX + margin &&
        box.minX <= itemAt(item, MOST) + margin &&
        itemAt(item, 1) <= box.maxY + margin &&
        box.minY <= itemAt(item, MOST + 1) + margin &&
        itemAt(item, 2) <= box.maxZ + margin &&
        box.minZ <= itemAt(item, MOST + 2) + margin

    private fun nodeGapSq(node: Int, point: Vec3): Double {
        val x = maxOf(nodeAt(node, 0) - point.x, 0.0, point.x - nodeAt(node, MOST))
        val y = maxOf(nodeAt(node, 1) - point.y, 0.0, point.y - nodeAt(node, MOST + 1))
        val z = maxOf(nodeAt(node, 2) - point.z, 0.0, point.z - nodeAt(node, MOST + 2))
        return x * x + y * y + z * z
    }

    private fun itemGapSq(item: Int, point: Vec3): Double {
        val x = maxOf(itemAt(item, 0) - point.x, 0.0, point.x - itemAt(item, MOST))
        val y = maxOf(itemAt(item, 1) - point.y, 0.0, point.y - itemAt(item, MOST + 1))
        val z = maxOf(itemAt(item, 2) - point.z, 0.0, point.z - itemAt(item, MOST + 2))
        return x * x + y * y + z * z
    }

    private fun visitHolding(node: Int, point: Vec3, margin: Double, hits: Hits) {
        if (!nodeContains(node, point, margin)) return
        if (isLeaf(node)) {
            for (k in firsts[node] until leafEnd(node)) if (itemContains(k, point, margin)) hits.add(order[k])
        } else {
            visitHolding(node + 1, point, margin, hits)
            visitHolding(seconds[node], point, margin, hits)
        }
    }

    private fun visitOverlapping(node: Int, box: Aabb, margin: Double, hits: Hits) {
        if (!nodeOverlaps(node, box, margin)) return
        if (isLeaf(node)) {
            for (k in firsts[node] until leafEnd(node)) if (itemOverlaps(k, box, margin)) hits.add(order[k])
        } else {
            visitOverlapping(node + 1, box, margin, hits)
            visitOverlapping(seconds[node], box, margin, hits)
        }
    }

    /** Indices gathered with no number boxed, their array made at the first: most searches find none. */
    internal class Hits {
        private var indices: IntArray? = null
        private var count = 0

        fun add(index: Int) {
            var kept = indices ?: IntArray(FIRST_HITS)
            if (count == kept.size) kept = kept.copyOf(count * 2)
            kept[count++] = index
            indices = kept
        }

        fun sorted(): List<Int> = indices?.copyOf(count)?.also { it.sort() }?.asList() ?: emptyList()
    }

    internal companion object {
        /** The most boxes a leaf holds, tested one by one. */
        internal const val LEAF_SIZE = 8

        /** Where a box's most corner starts among its numbers, after its least, and how many numbers both take. */
        internal const val MOST = 3
        internal const val CORNER_NUMBERS = MOST * 2

        /** How many indices a search for boxes makes room for first. */
        private const val FIRST_HITS = 16

        /** The share by which a gap computed in floating point may exceed the distance it bounds. */
        private const val ROUNDING = 1e-12

        private val ALWAYS: (Aabb) -> Boolean = { true }
    }
}

/**
 * Boxes given by their least corners [lows] and most corners [highs], three numbers each, held in outward-rounded
 * single precision: every box holds what it held in double precision, at half the numbers' room and with no box object
 * made while building, for callers that test exact geometry on each hit.
 */
fun floatBoxTree(lows: DoubleArray, highs: DoubleArray): BoxTree = BoxTree(lows, highs)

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

/**
 * The index of the box nearest [point] by [distance], the first of them where several are as near: what a scan of
 * every box finds, from the few leaves that come near. [distance] is never less than the distance from [point] to
 * that box, so a node farther than the nearest found yet holds none nearer.
 */
fun BoxTree.nearest(point: Vec3, distance: IndexValue): Int? = nearestByGap(point) { i, _ -> distance.of(i) }

/** Whether any box in this tree holds [point] within [margin], with no list allocated. */
fun BoxTree.hasHolding(point: Vec3, margin: Double): Boolean = any(point, margin, { false }) { true }

/** Whether any box in this tree meets [box] within [margin], with no list allocated. */
fun BoxTree.hasOverlapping(box: Aabb, margin: Double): Boolean = anyOverlapping(box, margin) { true }

/** Whether [hit] holds for any box in this tree meeting [box] within [margin], with no list or box allocated. */
internal fun BoxTree.anyOverlapping(box: Aabb, margin: Double, hit: IndexTest): Boolean =
    count > 0 && anyOverlappingIn(this, 0, box, margin, hit)

/** Whether [hit] holds for any box in this tree for which [near] holds, under nodes [near] holds for. */
internal fun BoxTree.anyWhere(near: (Aabb) -> Boolean, hit: IndexTest): Boolean = count > 0 && anyWhereIn(this, 0, near, hit)

private fun anyWhereIn(tree: BoxTree, node: Int, near: (Aabb) -> Boolean, hit: IndexTest): Boolean {
    if (!near(tree.nodeBox(node))) return false
    val right = tree.seconds[node]
    return if (right == 0) {
        anyWhereInLeaf(tree, node, near, hit)
    } else {
        anyWhereIn(tree, node + 1, near, hit) || anyWhereIn(tree, right, near, hit)
    }
}

private fun anyWhereInLeaf(tree: BoxTree, node: Int, near: (Aabb) -> Boolean, hit: IndexTest): Boolean {
    val end = tree.leafEnd(node)
    for (k in tree.firsts[node] until end) {
        if (near(tree.itemBox(k)) && hit.of(tree.order[k])) return true
    }
    return false
}

private fun anyOverlappingIn(tree: BoxTree, node: Int, box: Aabb, margin: Double, hit: IndexTest): Boolean {
    if (!overlapsAt(tree.nodeBounds, tree.nodeFloatBounds, node * BoxTree.CORNER_NUMBERS, box, margin)) return false
    val right = tree.seconds[node]
    return if (right == 0) {
        anyOverlappingLeaf(tree, node, box, margin, hit)
    } else {
        anyOverlappingIn(tree, node + 1, box, margin, hit) || anyOverlappingIn(tree, right, box, margin, hit)
    }
}

private fun anyOverlappingLeaf(tree: BoxTree, node: Int, box: Aabb, margin: Double, hit: IndexTest): Boolean {
    val end = tree.leafEnd(node)
    for (k in tree.firsts[node] until end) {
        if (overlapsAt(tree.itemBounds, tree.itemFloatBounds, k * BoxTree.CORNER_NUMBERS, box, margin) && hit.of(tree.order[k])) {
            return true
        }
    }
    return false
}

private fun overlapsAt(doubles: DoubleArray?, floats: FloatArray?, at: Int, box: Aabb, margin: Double): Boolean = if (doubles != null) {
    doubles[at] <= box.maxX + margin &&
        box.minX <= doubles[at + BoxTree.MOST] + margin &&
        doubles[at + 1] <= box.maxY + margin &&
        box.minY <= doubles[at + BoxTree.MOST + 1] + margin &&
        doubles[at + 2] <= box.maxZ + margin &&
        box.minZ <= doubles[at + BoxTree.MOST + 2] + margin
} else {
    val f = checkNotNull(floats)
    f[at].toDouble() <= box.maxX + margin &&
        box.minX <= f[at + BoxTree.MOST].toDouble() + margin &&
        f[at + 1].toDouble() <= box.maxY + margin &&
        box.minY <= f[at + BoxTree.MOST + 1].toDouble() + margin &&
        f[at + 2].toDouble() <= box.maxZ + margin &&
        box.minZ <= f[at + BoxTree.MOST + 2].toDouble() + margin
}

/** Whether a value holds, asked of a number with nothing boxed, as a function's type boxes each. */
fun interface ValueTest {
    fun holds(value: Double): Boolean
}

/** What a search asks of each box it meets, by its [index]: whether it is counted, or a hit. */
fun interface IndexTest {
    fun of(index: Int): Boolean
}

/** Counts an integer contribution for each box index without boxing. */
fun interface IndexCount {
    fun of(index: Int): Int
}

/** A pair of indices, one of each of two trees' boxes, handed on with nothing boxed: true where no more are wanted. */
fun interface IndexPair {
    fun of(first: Int, second: Int): Boolean
}

internal fun Aabb.distanceTo(other: Aabb): Double {
    val x = maxOf(0.0, other.minX - maxX, minX - other.maxX)
    val y = maxOf(0.0, other.minY - maxY, minY - other.maxY)
    val z = maxOf(0.0, other.minZ - maxZ, minZ - other.maxZ)
    return sqrt(x * x + y * y + z * z)
}

/** The boxes put into box trees as they are built, and those gone through to part them: work, counted and never timed. */
internal object BoxTreeWork {
    @Volatile
    var boxes = 0L

    @Volatile
    var parted = 0L
}
