package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Halving
import dittocad.viewport.Projector
import dittocad.viewport.TreeOrder
import dittocad.viewport.floatAbove
import dittocad.viewport.floatBelow
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Boxes, each [lows] to [highs] three by three, in a tree that finds those a ray passes near, however the view is
 * turned: what the pointer may be over, looked up without placing anything on the screen first. Made once for what it
 * holds, as a body's corners or the pieces of its edges, and kept while that is unchanged; turning the view costs it
 * nothing. What it answers is a superset of what is within reach: the caller measures each exactly. The boxes are
 * read while the tree is made and not kept: its nodes hold all a search asks.
 */
internal class SightTree(lows: DoubleArray, highs: DoubleArray) {
    /** An item found, by its index: a function type would box each index past 127. */
    fun interface Found {
        fun item(index: Int)
    }

    private val count = lows.size / AXES

    // The items in tree order ([TreeOrder]), and each node's box and its first item; a node's children follow it.
    // Written into plain arrays as large as the nodes can be, at most two for each item: lists of boxed numbers made a
    // box for every number of every node, most of what an edited body's trees cost (2026-11-24). A leaf holds its items
    // up to where the node made after it starts, as the nodes are made in order: none keeps its size.
    private var building: IntArray? = IntArray(count) { it }
    private val order: TreeOrder
    private val most = 2 * count + 1
    private var nodes = 0
    private var buildLows: DoubleArray? = DoubleArray(most * AXES)
    private var buildHighs: DoubleArray? = DoubleArray(most * AXES)

    // Each node's box kept in floats, rounded outward so it still holds what it holds: half the numbers' room of the
    // RC buggy's snap trees (2026-12-03), and a node's box only says whether to look inside it.
    private val nodeLows: FloatArray
    private val nodeHighs: FloatArray
    private var firsts = IntArray(most)
    private var seconds = IntArray(most)

    // How many levels below the root the tree goes.
    private var deepest = 0

    /** How deep a search's stack of nodes waiting grows at most: each node taken off it puts two on, a level down. */
    val stackDepth: Int get() = deepest + 2

    init {
        val made = checkNotNull(building)
        if (count > 0) Building(lows, highs, made).build(0, count, 0)
        order = TreeOrder.of(made)
        building = null
        // Cut to the nodes made, so a tree kept holds no more than it uses.
        val (lows, highs) = checkNotNull(buildLows) to checkNotNull(buildHighs)
        nodeLows = FloatArray(nodes * AXES) { floatBelow(lows[it]) }
        nodeHighs = FloatArray(nodes * AXES) { floatAbove(highs[it]) }
        buildLows = null
        buildHighs = null
        firsts = firsts.copyOf(nodes)
        seconds = seconds.copyOf(nodes)
    }

    /** Where the items of leaf [node] end in [order]: where the node made after it starts. */
    private fun until(node: Int): Int = if (node + 1 < nodes) firsts[node + 1] else count

    /**
     * Each item whose box [screen] draws within [reach] pixels of [pixel]: judged by the rectangle every corner of a box
     * is drawn in, which holds all of it, so a node far from the pointer on the screen is passed by however near the
     * pointer's line of sight it lies in depth. Returns how many nodes it looked at.
     */
    fun near(screen: Projector, pixel: Offset, reach: Float, each: Found, pending: IntArray = IntArray(stackDepth)): Int {
        if (count == 0) return 0
        require(pending.size >= stackDepth) { "a stack of ${pending.size} for a tree that needs $stackDepth" }
        // Nodes still to look at, as a stack of indices: a lookup boxes nothing. Each node looked at leaves at most one
        // more than it took, so the stack is never deeper than the tree, a few dozen numbers.
        val corner = FloatArray(2)
        var size = 1
        var visited = 0
        pending[0] = 0
        while (size > 0) {
            val node = pending[--size]
            visited++
            if (offBy(screen, pixel, node, corner) > reach) continue
            val second = seconds[node]
            if (second < 0) {
                for (at in firsts[node] until until(node)) each.item(order[at])
            } else {
                pending[size++] = node + 1
                pending[size++] = second
            }
        }
        return visited
    }

    /**
     * The items in order of how near [pixel] their boxes may be drawn by [screen], the nearest first: a node is opened
     * only while its box, every corner of it put on the screen, may be drawn nearer than [within] says an item has been
     * found, so a search ends a few nodes after the nearest item, however many the tree holds and however far from the
     * pointer that item is drawn. Returns how many nodes it looked at.
     */
    fun nearest(screen: Projector, pixel: Offset, within: () -> Double, each: Found): Int {
        if (count == 0) return 0
        val open = NodeHeap()
        val corner = FloatArray(2)
        var visited = 0
        open.add(0, offBy(screen, pixel, 0, corner))
        while (open.size > 0) {
            val off = open.lowest()
            val node = open.take()
            visited++
            if (off > within()) break
            val second = seconds[node]
            if (second < 0) {
                for (at in firsts[node] until until(node)) each.item(order[at])
            } else {
                open.add(node + 1, offBy(screen, pixel, node + 1, corner))
                open.add(second, offBy(screen, pixel, second, corner))
            }
        }
        return visited
    }

    /**
     * How many pixels from [pixel] [node]'s box is drawn at the least: from the rectangle its corners are drawn in, which
     * holds all of it; none for a box reaching behind the eye, which may be drawn anywhere.
     */
    private fun offBy(screen: Projector, pixel: Offset, node: Int, corner: FloatArray): Double {
        val base = node * AXES
        var (left, top) = Float.POSITIVE_INFINITY to Float.POSITIVE_INFINITY
        var (right, bottom) = Float.NEGATIVE_INFINITY to Float.NEGATIVE_INFINITY
        for (which in 0 until CORNERS) {
            val x = if (which and 1 == 0) nodeLows[base] else nodeHighs[base]
            val y = if (which and 2 == 0) nodeLows[base + 1] else nodeHighs[base + 1]
            val z = if (which and 4 == 0) nodeLows[base + 2] else nodeHighs[base + 2]
            if (!screen.projectInto(x.toDouble(), y.toDouble(), z.toDouble(), corner, 0)) return 0.0
            left = min(left, corner[0])
            right = max(right, corner[0])
            top = min(top, corner[1])
            bottom = max(bottom, corner[1])
        }
        val across = max(max(left - pixel.x, pixel.x - right), 0f)
        val down = max(max(top - pixel.y, pixel.y - bottom), 0f)
        return sqrt((across * across + down * down).toDouble())
    }

    /** Nodes waiting to be opened, the one that may be drawn nearest on top: grown as a search needs, a few dozen. */
    private class NodeHeap {
        private var nodes = IntArray(START)
        private var offs = DoubleArray(START)
        var size = 0
            private set

        fun lowest() = offs[0]

        fun add(node: Int, off: Double) {
            if (size == nodes.size) {
                nodes = nodes.copyOf(size * 2)
                offs = offs.copyOf(size * 2)
            }
            var at = size++
            while (at > 0 && offs[(at - 1) / 2] > off) {
                nodes[at] = nodes[(at - 1) / 2]
                offs[at] = offs[(at - 1) / 2]
                at = (at - 1) / 2
            }
            nodes[at] = node
            offs[at] = off
        }

        fun take(): Int {
            val top = nodes[0]
            size--
            val node = nodes[size]
            val off = offs[size]
            var at = 0
            while (true) {
                var child = 2 * at + 1
                if (child >= size) break
                if (child + 1 < size && offs[child + 1] < offs[child]) child++
                if (offs[child] >= off) break
                nodes[at] = nodes[child]
                offs[at] = offs[child]
                at = child
            }
            nodes[at] = node
            offs[at] = off
            return top
        }

        private companion object {
            const val START = 32
        }
    }

    /** What a tree is made from, the corners of its boxes, read only while it is made. */
    private inner class Building(private val lows: DoubleArray, private val highs: DoubleArray, private val order: IntArray) {
        private val halving = Halving(lows, highs)
        private val boxLows = checkNotNull(buildLows)
        private val boxHighs = checkNotNull(buildHighs)

        /** The node for items [from] until [until] of [order], made with its children; its index. */
        fun build(from: Int, until: Int, level: Int): Int {
            deepest = max(deepest, level)
            val node = nodes++
            val base = node * AXES
            for (axis in 0 until AXES) {
                boxLows[base + axis] = Double.POSITIVE_INFINITY
                boxHighs[base + axis] = Double.NEGATIVE_INFINITY
            }
            for (at in from until until) {
                val item = order[at] * AXES
                for (axis in 0 until AXES) {
                    boxLows[base + axis] = min(boxLows[base + axis], lows[item + axis])
                    boxHighs[base + axis] = max(boxHighs[base + axis], highs[item + axis])
                }
            }
            firsts[node] = from
            seconds[node] = -1
            if (until - from > LEAF) {
                // Halved along its longest side, by the items' middles.
                var axis = 0
                for (next in 1 until AXES) {
                    if (boxHighs[base + next] - boxLows[base + next] > boxHighs[base + axis] - boxLows[base + axis]) axis = next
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
        private const val AXES = 3
        private const val LEAF = 8
        private const val CORNERS = 8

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
