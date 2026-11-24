package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.viewport.Halving
import dittocad.viewport.Ray
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Boxes, each [lows] to [highs] three by three, in a tree that finds those a ray passes near, however the view is
 * turned: what the pointer may be over, looked up without placing anything on the screen first. Made once for what it
 * holds, as a body's corners or the pieces of its edges, and kept while that is unchanged; turning the view costs it
 * nothing. What it answers is a superset of what is within reach: the caller measures each exactly.
 */
internal class SightTree(private val lows: DoubleArray, private val highs: DoubleArray) {
    /** How wide a pick reaches at a distance along the ray: a function type would box each distance and answer. */
    fun interface Reach {
        fun at(distance: Double): Double
    }

    /** An item found, by its index: a function type would box each index past 127. */
    fun interface Found {
        fun item(index: Int)
    }

    private val count = lows.size / AXES

    // The items in tree order, and each node's box, its first item and how many it holds; a node's children follow it.
    // Written into plain arrays as large as the nodes can be, at most two for each item: lists of boxed numbers made a
    // box for every number of every node, most of what an edited body's trees cost (2026-11-24).
    private val order = IntArray(count) { it }
    private val most = 2 * count + 1
    private var nodes = 0
    private val halving = Halving(lows, highs)
    private var nodeLows = DoubleArray(most * AXES)
    private var nodeHighs = DoubleArray(most * AXES)
    private var firsts = IntArray(most)
    private var sizes = IntArray(most)
    private var seconds = IntArray(most)

    // How many levels below the root the tree goes.
    private var deepest = 0

    /** How deep a search's stack of nodes waiting grows at most: each node taken off it puts two on, a level down. */
    val stackDepth: Int get() = deepest + 2

    init {
        if (count > 0) build(0, count, 0)
        // Cut to the nodes made, so a tree kept holds no more than it uses.
        nodeLows = nodeLows.copyOf(nodes * AXES)
        nodeHighs = nodeHighs.copyOf(nodes * AXES)
        firsts = firsts.copyOf(nodes)
        sizes = sizes.copyOf(nodes)
        seconds = seconds.copyOf(nodes)
    }

    /**
     * Each item whose box comes within [reach] of [ray] at its distance along the ray: [reach] the width a pick reaches
     * there, which grows with the distance in a perspective view and is the same everywhere in a parallel one. Returns how
     * many nodes it looked at.
     */
    fun near(ray: Ray, reach: Reach, each: Found, pending: IntArray = IntArray(stackDepth)): Int {
        if (count == 0) return 0
        require(pending.size >= stackDepth) { "a stack of ${pending.size} for a tree that needs $stackDepth" }
        // Nodes still to look at, as a stack of indices: a lookup boxes nothing. Each node looked at leaves at most one
        // more than it took, so the stack is never deeper than the tree, a few dozen numbers.
        var size = 1
        var visited = 0
        pending[0] = 0
        while (size > 0) {
            val node = pending[--size]
            visited++
            if (!passes(ray, reach, node)) continue
            val second = seconds[node]
            if (second < 0) {
                for (at in firsts[node] until firsts[node] + sizes[node]) each.item(order[at])
            } else {
                pending[size++] = node + 1
                pending[size++] = second
            }
        }
        return visited
    }

    /** Whether any point of [node]'s box may lie within reach of [ray]: judged by the ball round the box, generously. */
    private fun passes(ray: Ray, reach: Reach, node: Int): Boolean {
        val base = node * AXES
        val half = sqrt(
            square(nodeHighs[base] - nodeLows[base]) + square(nodeHighs[base + 1] - nodeLows[base + 1]) +
                square(nodeHighs[base + 2] - nodeLows[base + 2]),
        ) / 2
        val vx = centre(base, 0) - ray.origin.x
        val vy = centre(base, 1) - ray.origin.y
        val vz = centre(base, 2) - ray.origin.z
        val along = vx * ray.direction.x + vy * ray.direction.y + vz * ray.direction.z
        val farthest = along + half
        if (farthest < ray.from) return false
        val off = sqrt(square(vx - ray.direction.x * along) + square(vy - ray.direction.y * along) + square(vz - ray.direction.z * along))
        return off - half <= reach.at(max(farthest, 0.0)) * SLACK
    }

    private fun centre(base: Int, axis: Int) = (nodeLows[base + axis] + nodeHighs[base + axis]) / 2

    /** The node for items [from] until [until] of [order], made with its children; its index. */
    private fun build(from: Int, until: Int, level: Int): Int {
        deepest = max(deepest, level)
        val node = nodes++
        val base = node * AXES
        for (axis in 0 until AXES) {
            nodeLows[base + axis] = Double.POSITIVE_INFINITY
            nodeHighs[base + axis] = Double.NEGATIVE_INFINITY
        }
        for (at in from until until) {
            val item = order[at] * AXES
            for (axis in 0 until AXES) {
                nodeLows[base + axis] = min(nodeLows[base + axis], lows[item + axis])
                nodeHighs[base + axis] = max(nodeHighs[base + axis], highs[item + axis])
            }
        }
        firsts[node] = from
        sizes[node] = until - from
        seconds[node] = -1
        if (until - from > LEAF) {
            // Halved along its longest side, by the items' middles.
            var axis = 0
            for (next in 1 until AXES) {
                if (nodeHighs[base + next] - nodeLows[base + next] > nodeHighs[base + axis] - nodeLows[base + axis]) axis = next
            }
            halving.halve(order, from, until, axis)
            val half = (from + until) / 2
            build(from, half, level + 1)
            seconds[node] = build(half, until, level + 1)
        }
        return node
    }

    private fun square(x: Double) = x * x

    companion object {
        private const val AXES = 3
        private const val LEAF = 8

        // How much wider than the pick's reach a box may pass: the reach is worked out at the box's far side.
        private const val SLACK = 1.5

        /** Points, each a box of no size. */
        fun ofPoints(points: List<Vec3>): SightTree {
            val flat = DoubleArray(points.size * AXES)
            points.forEachIndexed { index, point ->
                flat[index * AXES] = point.x
                flat[index * AXES + 1] = point.y
                flat[index * AXES + 2] = point.z
            }
            return SightTree(flat, flat)
        }

        /** The straight pieces of [lines], each from one point of a line to the next: their boxes, line by line. */
        fun ofPieces(lines: List<List<Vec3>>): SightTree {
            val count = lines.sumOf { maxOf(0, it.size - 1) }
            val lows = DoubleArray(count * AXES)
            val highs = DoubleArray(count * AXES)
            var index = 0
            for (points in lines) {
                for (at in 0 until points.size - 1) {
                    val a = points[at]
                    val b = points[at + 1]
                    lows[index * AXES] = min(a.x, b.x)
                    lows[index * AXES + 1] = min(a.y, b.y)
                    lows[index * AXES + 2] = min(a.z, b.z)
                    highs[index * AXES] = max(a.x, b.x)
                    highs[index * AXES + 1] = max(a.y, b.y)
                    highs[index * AXES + 2] = max(a.z, b.z)
                    index++
                }
            }
            return SightTree(lows, highs)
        }
    }
}
