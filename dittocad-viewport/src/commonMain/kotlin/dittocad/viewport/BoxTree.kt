package dittocad.viewport

import dittocad.kernel.math.Aabb
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Boxes in a tree that finds those a ray enters before some distance, the nearest boxes looked at first: so a ray asks
 * after the few faces near it, not after every face there is. Made once for what it holds, a body's faces, and kept while
 * that is unchanged; turning the view costs it nothing. Its nodes are flat arrays, so looking things up boxes nothing.
 * The boxes are given as their low and high corners, [lows] and [highs], three numbers each, or as [Aabb]s: read while
 * the tree is made and not kept, as the tree's nodes hold all a search asks. A body's triangle trees kept the corners of
 * every triangle as well, a tenth of what the buggy held at rest (2026-11-27).
 */
internal class BoxTree(lows: DoubleArray, highs: DoubleArray, private val leaf: Int = LEAF) {
    /** [boxes] in a tree. */
    constructor(boxes: List<Aabb>) : this(cornersOf(boxes) { it.min }, cornersOf(boxes) { it.max })

    /** How far a search may still go, asked before each node: a function type would box each answer. */
    fun interface Within {
        fun now(): Double
    }

    /** An item found, by its index: a function type would box each index past 127. */
    fun interface Found {
        fun item(index: Int)
    }

    private val count = lows.size / AXES

    // The items in tree order, and each node's box, its first item and how many it holds; a node's first child follows
    // it, and its second is at [seconds], or -1 where it is a leaf. Made in arrays of just the size the tree takes: made
    // as lists of boxed numbers, a tree took 0.9 KB a box (2026-11-24).
    private val order = IntArray(count) { it }
    private val nodeCount = if (count == 0) 0 else nodesFor(count, leaf)

    // Each node's box in single precision, its low corner rounded down and its high one up, so it holds all it held in
    // double: a ray finds every item it found, and the buggy's triangle trees' boxes took half their 32 MB at rest.
    private val nodeLows = FloatArray(nodeCount * AXES)
    private val nodeHighs = FloatArray(nodeCount * AXES)
    private val firsts = IntArray(nodeCount)
    private val sizes = IntArray(nodeCount)
    private val seconds = IntArray(nodeCount)

    /** How many nodes are made so far, as the tree is made. */
    private var grown = 0

    /** How many levels below the root the tree goes. */
    private var deepest = 0

    init {
        if (count > 0) Building(lows, highs).build(0, count, 0)
    }

    /** How deep a search's stack of nodes waiting grows at most: each node taken off it puts two on, a level down. */
    val stackDepth: Int get() = deepest + 2

    /** How many nodes the tree has: what one lookup visits at most. */
    val nodes: Int get() = firsts.size

    /**
     * Hands [each] every item whose box [ray] enters before [within] says the search may stop, as far as is known when
     * the item is reached: [within] is asked again before each node, so it may shrink as [each] finds nearer things.
     * Returns how many nodes it looked at.
     */
    fun entered(ray: Ray, within: Within, each: Found, pending: IntArray = IntArray(minOf(firsts.size, STACK))): Int {
        if (count == 0) return 0
        // Nodes waiting are at most two a level, and a halving tree of any size that fits in memory is under 64 deep: a
        // search that asks often brings a stack of [STACK] of its own, kept from one search to the next.
        var size = 1
        var visited = 0
        pending[0] = 0
        while (size > 0) {
            val node = pending[--size]
            visited++
            if (entry(ray, node) >= within.now()) continue
            val second = seconds[node]
            if (second < 0) {
                for (at in firsts[node] until firsts[node] + sizes[node]) each.item(order[at])
            } else {
                // The nearer child last, so it is looked at first; chosen without a pair, which would box both.
                val firstNearer = entry(ray, node + 1) <= entry(ray, second)
                pending[size++] = if (firstNearer) second else node + 1
                pending[size++] = if (firstNearer) node + 1 else second
            }
        }
        return visited
    }

    /** How far along [ray] it enters [node]'s box, or infinity where it misses. */
    private fun entry(ray: Ray, node: Int): Double {
        var near = ray.from
        var far = Double.POSITIVE_INFINITY
        for (axis in 0 until AXES) {
            val origin = ray.origin.axis(axis)
            val direction = ray.direction.axis(axis)
            val low = nodeLows[node * AXES + axis].toDouble()
            val high = nodeHighs[node * AXES + axis].toDouble()
            if (abs(direction) < PARALLEL) {
                if (origin < low || origin > high) return Double.POSITIVE_INFINITY
            } else {
                val a = (low - origin) / direction
                val b = (high - origin) / direction
                near = max(near, min(a, b))
                far = min(far, max(a, b))
                if (near > far) return Double.POSITIVE_INFINITY
            }
        }
        return near
    }

    /** What a tree is made from, the corners of its boxes, read only while it is made. */
    private inner class Building(private val lows: DoubleArray, private val highs: DoubleArray) {
        private val halving = Halving(lows, highs)

        /** The node for items [from] until [until] of [order], made with its children; its index. */
        fun build(from: Int, until: Int, level: Int): Int {
            deepest = max(deepest, level)
            val node = grown++
            val at = node * AXES
            for (axis in 0 until AXES) {
                var low = Double.POSITIVE_INFINITY
                var high = Double.NEGATIVE_INFINITY
                for (index in from until until) {
                    val item = order[index] * AXES
                    low = min(low, lows[item + axis])
                    high = max(high, highs[item + axis])
                }
                nodeLows[at + axis] = below(low)
                nodeHighs[at + axis] = above(high)
            }
            firsts[node] = from
            sizes[node] = until - from
            seconds[node] = -1
            if (until - from > leaf) {
                // Halved along its longest side, by the items' middles.
                var axis = 0
                for (other in 1 until AXES) {
                    if (nodeHighs[at + other] - nodeLows[at + other] > nodeHighs[at + axis] - nodeLows[at + axis]) axis = other
                }
                halving.halve(order, from, until, axis)
                val half = (from + until) / 2
                build(from, half, level + 1)
                seconds[node] = build(half, until, level + 1)
            }
            return node
        }
    }

    companion object {
        /** The numbers of a box's corner: x, y and z. */
        const val AXES = 3
        private const val LEAF = 4

        /**
         * The most a leaf of a face's triangles holds: a ray tests a few more triangles in the leaf it enters, and the
         * tree has a quarter of the nodes, which held 29 MB of the buggy's at rest with four to a leaf (2026-12-03).
         */
        const val TRIANGLE_LEAF = 16

        /** The corners [corner] picks of [boxes], three numbers each. */
        private inline fun cornersOf(boxes: List<Aabb>, corner: (Aabb) -> dittocad.kernel.math.Vec3): DoubleArray {
            val corners = DoubleArray(boxes.size * AXES)
            boxes.forEachIndexed { index, box ->
                val at = corner(box)
                corners[index * AXES] = at.x
                corners[index * AXES + 1] = at.y
                corners[index * AXES + 2] = at.z
            }
            return corners
        }

        /** [value] in single precision, rounded down where it is not exact. */
        private fun below(value: Double): Float = value.toFloat().let { if (it.toDouble() > value) -upFrom(-it) else it }

        /** [value] in single precision, rounded up where it is not exact. */
        private fun above(value: Double): Float = value.toFloat().let { if (it.toDouble() < value) upFrom(it) else it }

        /** The float just above [value], a finite one: kotlin.math has none for floats on every platform. */
        private fun upFrom(value: Float): Float = when {
            value == 0f -> Float.MIN_VALUE
            value > 0f -> Float.fromBits(value.toRawBits() + 1)
            else -> Float.fromBits(value.toRawBits() - 1)
        }

        /** How many nodes a tree of [count] items has, halved as [build] halves them. */
        private fun nodesFor(count: Int, leaf: Int): Int =
            if (count <= leaf) 1 else 1 + nodesFor(count / 2, leaf) + nodesFor(count - count / 2, leaf)

        /** The deepest a search's stack of nodes waiting may grow. */
        const val STACK = 128

        // Rays parallel to a box's sides, to within this, enter it only from within its slab.
        private const val PARALLEL = 1e-12

        private fun dittocad.kernel.math.Vec3.axis(axis: Int): Double = when (axis) {
            0 -> x
            1 -> y
            else -> z
        }
    }
}
