package dittocad.kernel.math

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Boxes in a tree, each node holding the boxes of its two halves, split across the middle of its longest side: the
 * boxes near a point or a segment are found by going down only the nodes that come near it, not by testing every box,
 * so a body of thousands of faces finds the few by a point in a few dozen tests.
 */
class BoxTree(boxes: List<Aabb>, private val ceilings: DoubleArray? = null) {
    internal val leafSize: Int get() = LEAF_SIZE

    internal sealed interface Node {
        val box: Aabb

        /** The most any of the node's boxes may give [largest]: without bound where none was given. */
        val most: Double

        fun anyOverlapping(box: Aabb, margin: Double): Boolean

        // The caller already holds the leaf boxes or their points and can test them without making boxes again.
        fun anyInLeaves(near: (Aabb) -> Boolean, hit: IndexTest): Boolean = near(box) && when (this) {
            is Split -> low.anyInLeaves(near, hit) || high.anyInLeaves(near, hit)
            is Leaf -> indices.any { hit.of(it) }
        }

        fun anyWhere(near: (Aabb) -> Boolean, hit: IndexTest): Boolean = near(box) && when (this) {
            is Split -> low.anyWhere(near, hit) || high.anyWhere(near, hit)
            is Leaf -> indices.indices.any { near(boxAt(corners, it)) && hit.of(indices[it]) }
        }
    }

    /** A leaf of boxes [indices] names, their corners read into [corners] in the same order, least then most, number by number. */
    internal class Leaf(override val box: Aabb, val indices: IntArray, override val most: Double, val corners: DoubleArray) : Node {
        override fun anyOverlapping(box: Aabb, margin: Double): Boolean {
            if (!this.box.overlaps(box, margin)) return false
            for (k in indices.indices) {
                if (overlaps(corners, k * CORNER_NUMBERS, box, margin)) return true
            }
            return false
        }

        fun boxOf(k: Int): Aabb = boxAt(corners, k)

        /** How many of its boxes the segment [BoxTree.countMeeting] asks about meets, whose index [counted] holds for. */
        fun count(origin: Vec3, direction: Vec3, length: Double, counted: IndexTest): Int {
            var found = 0
            for (k in indices.indices) {
                if (meets(k * CORNER_NUMBERS, origin, direction, length) && counted.of(indices[k])) found++
            }
            return found
        }

        /** Whether the segment meets the box whose corners start at [at]: as [Aabb.meetsSegment] with no margin, number for number. */
        private fun meets(at: Int, origin: Vec3, direction: Vec3, length: Double): Boolean {
            val lx = corners[at]
            val ly = corners[at + 1]
            val lz = corners[at + 2]
            val hx = corners[at + MOST]
            val hy = corners[at + MOST + 1]
            val hz = corners[at + MOST + 2]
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

    internal class Split(override val box: Aabb, val low: Node, val high: Node) : Node {
        override val most: Double = maxOf(low.most, high.most)

        override fun anyOverlapping(box: Aabb, margin: Double): Boolean =
            this.box.overlaps(box, margin) && (low.anyOverlapping(box, margin) || high.anyOverlapping(box, margin))
    }

    /**
     * The tree holds its boxes only as its leaves' corners, not as the boxes it was given: a surface's spread of
     * points, tens of thousands to a tree, kept each point twice over and a box round it besides, and the trees of
     * many surfaces in one search filled the memory a test may take.
     */
    internal val root: Node? = if (boxes.isEmpty()) null else build(boxes, IntArray(boxes.size) { it }, 0, boxes.size, Random(boxes.size))

    init {
        BoxTreeWork.boxes += boxes.size
    }

    /**
     * The node of the boxes [indices] names from [from] up to [to]. Its halves are the boxes lower and higher along its
     * longest side, parted in place about their middle one with no sort: a spread of a surface's points, thousands to a
     * tree and a tree to each surface, is built in the time it takes to read them a few times over.
     */
    private fun build(boxes: List<Aabb>, indices: IntArray, from: Int, to: Int, pivots: Random): Node {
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
            least[0] = minOf(least[0], box.minX)
            least[1] = minOf(least[1], box.minY)
            least[2] = minOf(least[2], box.minZ)
            most[0] = maxOf(most[0], box.maxX)
            most[1] = maxOf(most[1], box.maxY)
            most[2] = maxOf(most[2], box.maxZ)
        }
        val size = Vec3(most[0] - least[0], most[1] - least[1], most[2] - least[2])
        val axis = when {
            size.x >= size.y && size.x >= size.z -> 0
            size.y >= size.z -> 1
            else -> 2
        }
        val half = from + (to - from) / 2
        part(boxes, indices, from to to, axis, pivots)
        val box = Aabb(Vec3(least[0], least[1], least[2]), Vec3(most[0], most[1], most[2]))
        return Split(box, build(boxes, indices, from, half, pivots), build(boxes, indices, half, to, pivots))
    }

    /** Twice the middle of box [index] along [axis]. */
    private fun place(boxes: List<Aabb>, index: Int, axis: Int): Double = boxes[index].let {
        when (axis) {
            0 -> it.minX + it.maxX
            1 -> it.minY + it.maxY
            else -> it.minZ + it.maxZ
        }
    }

    /**
     * Orders [indices] from the start of [span] up to its end, so that none before its middle place lies higher along [axis]
     * than any from it on (Hoare's selection): each pass parts a stretch about one of its boxes and goes on into the
     * side that holds the middle. The box is drawn from [pivots], the same ones each time a tree is built: at a place
     * fixed in the stretch it may be the worst there is every pass, as the middle one of the pieces of a face's outline
     * is, which run out to its far end and back, and the passes then grow as the square of the pieces.
     */
    private fun part(boxes: List<Aabb>, indices: IntArray, span: Pair<Int, Int>, axis: Int, pivots: Random) {
        val (from, to) = span
        val middle = from + (to - from) / 2
        var (low, high) = from to to - 1
        while (low < high) {
            BoxTreeWork.parted += high - low + 1
            val pivot = place(boxes, indices[pivots.nextInt(low, high + 1)], axis)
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
    fun holding(point: Vec3, margin: Double): List<Int> {
        val node = root ?: return emptyList()
        val hits = Hits()
        visitHolding(node, point, margin, hits)
        return hits.sorted()
    }

    /**
     * The indices, in increasing order, of the boxes [near] holds for: it must hold for a box holding any box it holds
     * for, as "meets a plane" or "holds a point" does, so a node it fails holds none.
     */
    fun where(near: (Aabb) -> Boolean): List<Int> = found(near)

    /** The indices, in increasing order, of the boxes meeting [box] within [margin]. */
    fun overlapping(box: Aabb, margin: Double): List<Int> {
        val node = root ?: return emptyList()
        val hits = Hits()
        visitOverlapping(node, box, margin, hits)
        return hits.sorted()
    }

    /** The indices, in increasing order, of the boxes the segment from [origin] along unit [direction] for [length] passes within [margin] of. */
    fun meeting(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Int> =
        found({ it.meetsSegment(origin, direction, length, margin) })

    /**
     * How many of the boxes the segment from [origin] along unit [direction] for [length] meets hold an index [counted]
     * holds for: as [meeting] with no margin, counted as found, no list or box made. A point asked whether it lies inside
     * a mesh, a ray up from it, made a box at every leaf the ray passed and a list of what it met.
     */
    fun countMeeting(origin: Vec3, direction: Vec3, length: Double, counted: IndexTest): Int {
        fun count(node: Node): Int = when {
            !node.box.meetsSegment(origin, direction, length, 0.0) -> 0
            node is Split -> count(node.low) + count(node.high)
            else -> (node as Leaf).count(origin, direction, length, counted)
        }
        return root?.let { count(it) } ?: 0
    }

    /**
     * As [nearest], [distance] told how far [point] lies outside each box it is asked of: every box no farther than the
     * nearest found is asked, whatever order the tree is gone through in.
     */
    fun nearestByGap(point: Vec3, distance: IndexGapValue): Int? {
        val start = root ?: return null
        val search = NearestSearch(point, distance)
        search.visit(start, gapSq(start.box, point))
        return search.best.takeIf { it >= 0 }
    }

    private class NearestSearch(private val point: Vec3, private val distance: IndexGapValue) {
        var best = -1
        private var bestDistance = Double.POSITIVE_INFINITY
        private var limitSq = Double.POSITIVE_INFINITY

        fun visit(node: Node, nodeGapSq: Double) {
            if (nodeGapSq > limitSq) return
            when (node) {
                is Leaf -> for (k in node.indices.indices) offer(node, k)
                is Split -> {
                    val low = gapSq(node.low.box, point)
                    val high = gapSq(node.high.box, point)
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

        private fun offer(leaf: Leaf, k: Int) {
            val boxGapSq = gapSq(leaf.corners, k * CORNER_NUMBERS, point)
            if (boxGapSq > limitSq) return
            val i = leaf.indices[k]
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
    fun any(point: Vec3, margin: Double, passed: ValueTest, hit: IndexTest): Boolean {
        fun anyIn(node: Node): Boolean = !passed.holds(node.most) && node.box.contains(point, margin) &&
            when (node) {
                is Leaf -> node.indices.indices.any { k ->
                    val index = node.indices[k]
                    !passed.holds(ceiling(index)) && holds(node.corners, k, point, margin) && hit.of(index)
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
     * indices, until [found] says no more are wanted: the two trees walked together, a pair of nodes gone into only where
     * their boxes overlap, so the work grows with the boxes and the pairs found, however the boxes lie. The number of
     * boxes tested, nodes' and leaves', is returned: work, counted.
     *
     * Given [into], this tree's boxes are carried by it into [other]'s frame, each by the least box holding it placed:
     * two bodies' trees, each kept in its own frame, are walked together wherever the two are placed, and neither is
     * built again nor read whole when one moves.
     */
    fun overlapping(other: BoxTree, margin: Double, into: Transform? = null, room: Room = Room(), found: IndexPair): Long {
        val (mine, theirs) = (root ?: return 0L) to (other.root ?: return 0L)
        val walk = Walk(margin, into, room, found)
        walk.place(mine.box, 0)
        walk.go(mine, 0, theirs)
        return walk.tests
    }

    /**
     * One walk of two trees together: each pair found handed to [hit], which stops the walk where it holds, the boxes
     * tested counted. This tree's boxes, placed by [into], are written as numbers into [room], one slot of six a level
     * down the walk: two meshes apart, their trees walked for each pair of parts, made a box at every node.
     */
    private inner class Walk(val margin: Double, val into: Transform?, val room: Room, val hit: IndexPair) {
        var tests = 0L
        var stopped = false
        private var placed = room.placed

        fun go(a: Node, slot: Int, b: Node) {
            if (stopped) return
            tests++
            val at = slot * CORNER_NUMBERS
            if (!meets(placed, at, b.box, margin)) return
            when {
                a is Leaf && b is Leaf -> leaves(a, slot + 1, b)
                // The larger of the two is parted, so both go down together and neither is gone through whole.
                b is Leaf || (a is Split && diagonal(placed, at) >= b.box.diagonal()) -> (a as Split).let {
                    place(it.low.box, slot + 1)
                    go(it.low, slot + 1, b)
                    place(it.high.box, slot + 1)
                    go(it.high, slot + 1, b)
                }
                else -> (b as Split).let {
                    go(a, slot, it.low)
                    go(a, slot, it.high)
                }
            }
        }

        private val node = room.node
        private val box = room.box

        /** [given] placed by [into] into the walk's [slot]. */
        fun place(given: Aabb, slot: Int) {
            node[0] = given.minX
            node[1] = given.minY
            node[2] = given.minZ
            node[MOST] = given.maxX
            node[MOST + 1] = given.maxY
            node[MOST + 2] = given.maxZ
            place(node, 0, slot)
        }

        /** The box whose corners start at [from] in [corners], placed by [into] into the walk's [slot]. */
        private fun place(corners: DoubleArray, from: Int, slot: Int) {
            val at = slot * CORNER_NUMBERS
            if (at + CORNER_NUMBERS > placed.size) {
                placed = placed.copyOf(max(placed.size * 2, at + CORNER_NUMBERS))
                room.placed = placed
            }
            val move = into
            if (move == null) {
                corners.copyInto(placed, at, from, from + CORNER_NUMBERS)
                return
            }
            // As [Transform.placed]: the middle carried, and the half sides spread by the rows' sizes.
            for (k in 0 until MOST) {
                box[k] = (corners[from + k] + corners[from + MOST + k]) / 2
                box[MOST + k] = (corners[from + MOST + k] - corners[from + k]) / 2
            }
            axis(move.row0, move.translation.x, at)
            axis(move.row1, move.translation.y, at + 1)
            axis(move.row2, move.translation.z, at + 2)
        }

        /** One axis of the box held, middle then half sides, placed by [row] of the motion and its [shift] along that axis, written at [at] and its most. */
        private fun axis(row: Vec3, shift: Double, at: Int) {
            val middle = row.x * box[0] + row.y * box[1] + row.z * box[2] + shift
            val reach = abs(row.x) * box[MOST] + abs(row.y) * box[MOST + 1] + abs(row.z) * box[MOST + 2]
            placed[at] = middle - reach
            placed[at + MOST] = middle + reach
        }

        /** Whether the box whose corners start at [a] in [first] overlaps [box] within [margin]: as [Aabb.overlaps], number for number. */
        private fun meets(first: DoubleArray, a: Int, box: Aabb, margin: Double): Boolean = first[a] <= box.maxX + margin &&
            box.minX <= first[a + MOST] + margin &&
            first[a + 1] <= box.maxY + margin &&
            box.minY <= first[a + MOST + 1] + margin &&
            first[a + 2] <= box.maxZ + margin &&
            box.minZ <= first[a + MOST + 2] + margin

        /** The squared length of the diagonal of the box whose corners start at [a] in [corners]. */
        private fun diagonal(corners: DoubleArray, a: Int): Double {
            val x = corners[a + MOST] - corners[a]
            val y = corners[a + MOST + 1] - corners[a + 1]
            val z = corners[a + MOST + 2] - corners[a + 2]
            return x * x + y * y + z * z
        }

        private fun leaves(a: Leaf, slot: Int, b: Leaf) {
            val at = slot * CORNER_NUMBERS
            for (i in a.indices.indices) {
                place(a.corners, i * CORNER_NUMBERS, slot)
                for (j in b.indices.indices) {
                    tests++
                    if (meet(placed, at, b.corners, j * CORNER_NUMBERS, margin) && hit.of(a.indices[i], b.indices[j])) {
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
    private fun visitHolding(node: Node, point: Vec3, margin: Double, hits: Hits) {
        if (!node.box.contains(point, margin)) return
        when (node) {
            is Leaf -> for (k in node.indices.indices) if (holds(node.corners, k, point, margin)) hits.add(node.indices[k])
            is Split -> {
                visitHolding(node.low, point, margin, hits)
                visitHolding(node.high, point, margin, hits)
            }
        }
    }

    private fun visitOverlapping(node: Node, box: Aabb, margin: Double, hits: Hits) {
        if (!node.box.overlaps(box, margin)) return
        when (node) {
            is Leaf -> for (k in node.indices.indices) {
                if (overlaps(node.corners, k * CORNER_NUMBERS, box, margin)) hits.add(node.indices[k])
            }
            is Split -> {
                visitOverlapping(node.low, box, margin, hits)
                visitOverlapping(node.high, box, margin, hits)
            }
        }
    }

    /**
     * The indices, in increasing order, of the boxes [near] holds for, under nodes it holds for. Gathered as numbers and
     * sorted as numbers: a spline's nearest search asks this of its pieces millions of times in a collision search, and a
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

    /** Indices gathered with no number boxed, their array made at the first: most searches find none (0.9 GB of the RC buggy's collision search). */
    private class Hits {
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

    private companion object {
        private fun boxAt(corners: DoubleArray, k: Int): Aabb = (k * CORNER_NUMBERS).let { at ->
            val high = at + MOST
            Aabb(Vec3(corners[at], corners[at + 1], corners[at + 2]), Vec3(corners[high], corners[high + 1], corners[high + 2]))
        }

        /** The most boxes a leaf holds, tested one by one. */
        const val LEAF_SIZE = 8

        /** Where a box's most corner starts among its numbers, after its least, and how many numbers both take. */
        const val MOST = 3
        const val CORNER_NUMBERS = MOST * 2

        /** How many indices a search for boxes makes room for first. */
        const val FIRST_HITS = 16

        /** The share by which a gap computed in floating point may exceed the distance it bounds. */
        const val ROUNDING = 1e-12

        /** Whether the box whose corners start at [at] in [corners] meets [box] within [margin]: as [Aabb.overlaps], number for number. */
        fun overlaps(corners: DoubleArray, at: Int, box: Aabb, margin: Double): Boolean = corners[at] <= box.maxX + margin &&
            box.minX <= corners[at + MOST] + margin &&
            corners[at + 1] <= box.maxY + margin &&
            box.minY <= corners[at + MOST + 1] + margin &&
            corners[at + 2] <= box.maxZ + margin &&
            box.minZ <= corners[at + MOST + 2] + margin

        fun gapSq(corners: DoubleArray, k: Int, point: Vec3): Double {
            val x = maxOf(corners[k] - point.x, 0.0, point.x - corners[k + MOST])
            val y = maxOf(corners[k + 1] - point.y, 0.0, point.y - corners[k + MOST + 1])
            val z = maxOf(corners[k + 2] - point.z, 0.0, point.z - corners[k + MOST + 2])
            return x * x + y * y + z * z
        }

        fun gapSq(box: Aabb, point: Vec3): Double {
            val x = maxOf(box.minX - point.x, 0.0, point.x - box.maxX)
            val y = maxOf(box.minY - point.y, 0.0, point.y - box.maxY)
            val z = maxOf(box.minZ - point.z, 0.0, point.z - box.maxZ)
            return x * x + y * y + z * z
        }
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

/**
 * The index of the box nearest [point] by [distance], the first of them where several are as near: what a scan of
 * every box finds, from the few leaves that come near. [distance] is never less than the distance from [point] to
 * that box, so a node farther than the nearest found yet holds none nearer.
 */
fun BoxTree.nearest(point: Vec3, distance: IndexValue): Int? = nearestByGap(point) { i, _ -> distance.of(i) }

/** Whether any box in this tree holds [point] within [margin], with no list allocated. */
fun BoxTree.hasHolding(point: Vec3, margin: Double): Boolean = any(point, margin, { false }) { true }

/** Whether any box in this tree meets [box] within [margin], with no list allocated. */
fun BoxTree.hasOverlapping(box: Aabb, margin: Double): Boolean = root?.anyOverlapping(box, margin) ?: false

/** Whether a value holds, asked of a number with nothing boxed, as a function's type boxes each. */
fun interface ValueTest {
    fun holds(value: Double): Boolean
}

/** What a search asks of each box it meets, by its [index]: whether it is counted, or a hit. */
fun interface IndexTest {
    fun of(index: Int): Boolean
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

/**
 * The box of [boxes] at [indices] from [from] to [to], as [Aabb.union] folds them from the first, number by number:
 * a box made at each of a leaf's boxes was a fifth of what a tree's building made.
 */
private fun leafBox(boxes: List<Aabb>, indices: IntArray, from: Int, to: Int): Aabb {
    val first = boxes[indices[from]]
    var lx = first.minX
    var ly = first.minY
    var lz = first.minZ
    var hx = first.maxX
    var hy = first.maxY
    var hz = first.maxZ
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

/** The boxes put into box trees as they are built, and those gone through to part them: work, counted and never timed. */
internal object BoxTreeWork {
    @Volatile
    var boxes = 0L

    @Volatile
    var parted = 0L
}
