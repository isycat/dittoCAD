package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.IndexTest
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.leafEnd
import dittocad.kernel.math.nodeAt
import kotlin.math.sqrt

internal object BendLookupWork {
    var nodes = 0L
    var candidates = 0L
    var reused = 0L
}

// A completed search keeps at most one leaf's worth of candidates and six planes separating all the boxes it skipped.
internal sealed class BendLookup(private val tree: BoxTree) {
    class Spans(tree: BoxTree, private val hulls: List<Aabb>) : BendLookup(tree) {
        override fun near(window: Window, index: Int): Boolean = window.near(hulls[index])
    }

    class Side(private val points: List<Vec3>) : BendLookup(BoxTree(points.map { Aabb(it, it) })) {
        override fun near(window: Window, index: Int): Boolean = window.near(points[index])
    }

    protected abstract fun near(window: Window, index: Int): Boolean

    private val windows = perThread { Window(tree.leafSize) }

    fun any(p: Vec3, margin: Double, hit: IndexTest): Boolean {
        if (tree.count == 0) return false
        val window = windows.get().takeUnless { it.busy } ?: Window(tree.leafSize)
        return window.search(p, margin, hit) { visit(0, window, hit) }
    }

    /** Like [any], writing the six planes separating skipped boxes into [out] unless [hit] stopped early. */
    fun searchBounds(p: Vec3, margin: Double, hit: IndexTest, out: BoxBounds): Boolean {
        if (tree.count == 0) return false
        val window = windows.get().takeUnless { it.busy } ?: Window(tree.leafSize)
        val stopped = window.search(p, margin, hit) { visit(0, window, hit) }
        if (!stopped) window.writeBounds(out)
        return stopped
    }

    private fun visit(node: Int, window: Window, hit: IndexTest): Boolean {
        if (!window.visit(tree, node)) return false
        val right = tree.seconds[node]
        return if (right == 0) {
            visitLeaf(node, window, hit)
        } else {
            visit(node + 1, window, hit) || visit(right, window, hit)
        }
    }

    private fun visitLeaf(node: Int, window: Window, hit: IndexTest): Boolean {
        val end = tree.leafEnd(node)
        for (k in tree.firsts[node] until end) {
            val index = tree.order[k]
            if (near(window, index) && window.take(index, hit)) return true
        }
        return false
    }

    protected class Window(size: Int) {
        private var centre = Vec3.ZERO
        private var reach = 0.0
        private var ready = false
        var busy = false
            private set
        private val indices = IntArray(size)
        private var count = 0
        private val x = Limits()
        private val y = Limits()
        private val z = Limits()
        private var nodes = 0L

        inline fun search(p: Vec3, margin: Double, hit: IndexTest, walk: () -> Boolean): Boolean {
            busy = true
            try {
                if (ready && covers(p, margin)) {
                    BendLookupWork.reused++
                    return any(hit)
                }
                restart(p, margin)
                val stopped = walk()
                BendLookupWork.nodes += nodes
                ready = !stopped && count <= indices.size
                return stopped
            } finally {
                busy = false
            }
        }

        private fun restart(p: Vec3, margin: Double) {
            ready = false
            count = 0
            nodes = 0L
            centre = p
            reach = margin
            x.clear()
            y.clear()
            z.clear()
        }

        fun take(index: Int, hit: IndexTest): Boolean {
            if (count < indices.size) indices[count] = index
            count++
            BendLookupWork.candidates++
            return hit.of(index)
        }

        fun visit(tree: BoxTree, node: Int): Boolean {
            nodes++
            return x.near(tree.nodeAt(node, 0), tree.nodeAt(node, BoxTree.MOST), centre.x, reach) &&
                y.near(tree.nodeAt(node, 1), tree.nodeAt(node, BoxTree.MOST + 1), centre.y, reach) &&
                z.near(tree.nodeAt(node, 2), tree.nodeAt(node, BoxTree.MOST + 2), centre.z, reach)
        }

        fun near(box: Aabb): Boolean = x.near(box.minX, box.maxX, centre.x, reach) &&
            y.near(box.minY, box.maxY, centre.y, reach) && z.near(box.minZ, box.maxZ, centre.z, reach)

        fun near(p: Vec3): Boolean = x.near(p.x, p.x, centre.x, reach) &&
            y.near(p.y, p.y, centre.y, reach) && z.near(p.z, p.z, centre.z, reach)

        fun covers(p: Vec3, margin: Double): Boolean = x.holds(p.x, margin) && y.holds(p.y, margin) && z.holds(p.z, margin)

        fun writeBounds(out: BoxBounds) {
            out.lowX = x.low
            out.highX = x.high
            out.lowY = y.low
            out.highY = y.high
            out.lowZ = z.low
            out.highZ = z.high
        }

        fun any(hit: IndexTest): Boolean = (0 until count).any {
            BendLookupWork.candidates++
            hit.of(indices[it])
        }
    }

    private class Limits {
        var low = Double.NEGATIVE_INFINITY
            private set
        var high = Double.POSITIVE_INFINITY
            private set

        fun clear() {
            low = Double.NEGATIVE_INFINITY
            high = Double.POSITIVE_INFINITY
        }

        fun near(min: Double, max: Double, at: Double, margin: Double): Boolean {
            when {
                below(at, min, margin) -> high = minOf(high, min)
                above(at, max, margin) -> low = maxOf(low, max)
                else -> return true
            }
            return false
        }

        fun holds(at: Double, margin: Double): Boolean = above(at, low, margin) && below(at, high, margin)

        // Keep the comparisons used by both box containment and point distance, including at rounded boundaries.
        private fun below(at: Double, min: Double, margin: Double): Boolean = at < min - margin && distance(min - at) > margin

        private fun above(at: Double, max: Double, margin: Double): Boolean = at > max + margin && distance(at - max) > margin

        private fun distance(gap: Double): Double = sqrt(gap * gap)
    }
}

internal class BoxBounds {
    var lowX = Double.NEGATIVE_INFINITY
    var highX = Double.POSITIVE_INFINITY
    var lowY = Double.NEGATIVE_INFINITY
    var highY = Double.POSITIVE_INFINITY
    var lowZ = Double.NEGATIVE_INFINITY
    var highZ = Double.POSITIVE_INFINITY

    val nonEmpty: Boolean get() = lowX < highX && lowY < highY && lowZ < highZ

    fun reset() {
        lowX = Double.NEGATIVE_INFINITY
        highX = Double.POSITIVE_INFINITY
        lowY = Double.NEGATIVE_INFINITY
        highY = Double.POSITIVE_INFINITY
        lowZ = Double.NEGATIVE_INFINITY
        highZ = Double.POSITIVE_INFINITY
    }

    fun invalidate() {
        lowX = Double.POSITIVE_INFINITY
    }

    fun intersectPadded(other: BoxBounds, pad: Double) {
        lowX = maxOf(lowX, other.lowX + pad)
        highX = minOf(highX, other.highX - pad)
        lowY = maxOf(lowY, other.lowY + pad)
        highY = minOf(highY, other.highY - pad)
        lowZ = maxOf(lowZ, other.lowZ + pad)
        highZ = minOf(highZ, other.highZ - pad)
    }

    fun extendsBeyond(other: BoxBounds): Boolean =
        lowX < other.lowX || highX > other.highX || lowY < other.lowY || highY > other.highY || lowZ < other.lowZ || highZ > other.highZ

    fun tighten(box: Aabb, p: Vec3, pad: Double, shift: Vec3 = Vec3.ZERO): Boolean {
        val gLx = p.x - (box.maxX + shift.x)
        val gHx = (box.minX + shift.x) - p.x
        val gLy = p.y - (box.maxY + shift.y)
        val gHy = (box.minY + shift.y) - p.y
        val gLz = p.z - (box.maxZ + shift.z)
        val gHz = (box.minZ + shift.z) - p.z
        val bestGap = maxOf(gLx, gHx, gLy, gHy, gLz, gHz)
        if (bestGap <= pad) return false
        when (bestGap) {
            gLx -> lowX = maxOf(lowX, box.maxX + shift.x + pad)
            gHx -> highX = minOf(highX, box.minX + shift.x - pad)
            gLy -> lowY = maxOf(lowY, box.maxY + shift.y + pad)
            gHy -> highY = minOf(highY, box.minY + shift.y - pad)
            gLz -> lowZ = maxOf(lowZ, box.maxZ + shift.z + pad)
            else -> highZ = minOf(highZ, box.minZ + shift.z - pad)
        }
        return true
    }
}
