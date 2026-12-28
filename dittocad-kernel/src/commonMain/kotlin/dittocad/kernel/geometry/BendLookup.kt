package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.IndexTest
import dittocad.kernel.math.Vec3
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
        val root = tree.root ?: return false
        val window = windows.get().takeUnless { it.busy } ?: Window(tree.leafSize)
        return window.search(p, margin, hit) { visit(root, window, hit) }
    }

    private fun visit(node: BoxTree.Node, window: Window, hit: IndexTest): Boolean = window.visit(node.box) && when (node) {
        is BoxTree.Split -> visit(node.low, window, hit) || visit(node.high, window, hit)
        is BoxTree.Leaf -> node.indices.any { near(window, it) && window.take(it, hit) }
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

        fun visit(box: Aabb): Boolean {
            nodes++
            return near(box)
        }

        fun near(box: Aabb): Boolean = x.near(box.minX, box.maxX, centre.x, reach) &&
            y.near(box.minY, box.maxY, centre.y, reach) && z.near(box.minZ, box.maxZ, centre.z, reach)

        fun near(p: Vec3): Boolean = x.near(p.x, p.x, centre.x, reach) &&
            y.near(p.y, p.y, centre.y, reach) && z.near(p.z, p.z, centre.z, reach)

        fun covers(p: Vec3, margin: Double): Boolean = x.holds(p.x, margin) && y.holds(p.y, margin) && z.holds(p.z, margin)

        fun any(hit: IndexTest): Boolean = (0 until count).any {
            BendLookupWork.candidates++
            hit.of(indices[it])
        }
    }

    private class Limits {
        private var low = Double.NEGATIVE_INFINITY
        private var high = Double.POSITIVE_INFINITY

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
