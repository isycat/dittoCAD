package dittocad.kernel.math

// Each bound is in the first tree's frame; a closer pair tightens both descents.
internal fun BoxTree.nearestPairs(other: BoxTree, into: Transform, limit: () -> Double, visit: (Int, Int) -> Unit) {
    NearestPairs(into, limit, visit).descend(root ?: return, other.root ?: return)
}

private class NearestPairs(private val into: Transform, private val limit: () -> Double, private val visit: (Int, Int) -> Unit) {
    fun descend(a: BoxTree.Node, b: BoxTree.Node) {
        val placed = into.placed(b.box)
        if (a.box.distanceTo(placed) >= limit()) return
        when {
            a is BoxTree.Split && (b !is BoxTree.Split || a.box.size.length >= placed.size.length) ->
                nearerFirst(a) { it.box.distanceTo(placed) }.forEach { descend(it, b) }
            b is BoxTree.Split -> nearerFirst(b) { a.box.distanceTo(into.placed(it.box)) }.forEach { descend(a, it) }
            a is BoxTree.Leaf && b is BoxTree.Leaf -> among(a, b)
        }
    }

    private inline fun nearerFirst(split: BoxTree.Split, gap: (BoxTree.Node) -> Double): List<BoxTree.Node> =
        if (gap(split.low) <= gap(split.high)) listOf(split.low, split.high) else listOf(split.high, split.low)

    private fun among(a: BoxTree.Leaf, b: BoxTree.Leaf) {
        val pairs = a.indices.indices.flatMap { i ->
            val box = a.boxOf(i)
            b.indices.indices.mapNotNull { j ->
                val gap = box.distanceTo(into.placed(b.boxOf(j)))
                if (gap < limit()) Triple(gap, a.indices[i], b.indices[j]) else null
            }
        }
        for ((gap, i, j) in pairs.sortedBy { it.first }) {
            if (gap >= limit()) break
            visit(i, j)
        }
    }
}
