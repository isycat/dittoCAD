package dittocad.kernel.math

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

// Each bound is in the first tree's frame; a closer pair tightens both descents.
internal fun BoxTree.nearestPairs(other: BoxTree, into: Transform, limit: () -> Double, visit: (Int, Int) -> Unit) {
    if (count == 0 || other.count == 0) return
    NearestPairs(this, other, into, limit, visit).descend(0, 0)
}

private class NearestPairs(
    private val first: BoxTree,
    private val second: BoxTree,
    private val into: Transform,
    private val limit: () -> Double,
    private val visit: (Int, Int) -> Unit,
) {
    private val leafCapacity = first.leafSize * second.leafSize
    private val work = DoubleArray(BoxTree.CORNER_NUMBERS)
    private val placedNode = DoubleArray(BoxTree.CORNER_NUMBERS)
    private val placedLow = DoubleArray(BoxTree.CORNER_NUMBERS)
    private val placedHigh = DoubleArray(BoxTree.CORNER_NUMBERS)
    private val placedLeaf = DoubleArray(second.leafSize * BoxTree.CORNER_NUMBERS)
    private val gaps = DoubleArray(leafCapacity)
    private val firsts = IntArray(leafCapacity)
    private val seconds = IntArray(leafCapacity)

    fun descend(a: Int, b: Int) {
        placeNode(b, placedNode, 0)
        if (gapNode(a, placedNode, 0) >= limit()) return
        val aRight = first.seconds[a]
        val bRight = second.seconds[b]
        when {
            aRight != 0 && (bRight == 0 || nodeDiagonalSq(a) >= diagonalSq(placedNode, 0)) -> {
                val lowGap = gapNode(a + 1, placedNode, 0)
                val highGap = gapNode(aRight, placedNode, 0)
                if (lowGap <= highGap) {
                    descend(a + 1, b)
                    descend(aRight, b)
                } else {
                    descend(aRight, b)
                    descend(a + 1, b)
                }
            }
            bRight != 0 -> {
                placeNode(b + 1, placedLow, 0)
                placeNode(bRight, placedHigh, 0)
                if (gapNode(a, placedLow, 0) <= gapNode(a, placedHigh, 0)) {
                    descend(a, b + 1)
                    descend(a, bRight)
                } else {
                    descend(a, bRight)
                    descend(a, b + 1)
                }
            }
            else -> among(a, b)
        }
    }

    private fun among(a: Int, b: Int) {
        val aFrom = first.firsts[a]
        val aEnd = first.leafEnd(a)
        val bFrom = second.firsts[b]
        val bEnd = second.leafEnd(b)
        val bCount = bEnd - bFrom
        for (j in 0 until bCount) placeItem(bFrom + j, placedLeaf, j * BoxTree.CORNER_NUMBERS)
        val cap = limit()
        var count = 0
        for (i in aFrom until aEnd) {
            val aIndex = first.order[i]
            for (j in 0 until bCount) {
                val gap = gapItem(i, placedLeaf, j * BoxTree.CORNER_NUMBERS)
                if (gap < cap) {
                    gaps[count] = gap
                    firsts[count] = aIndex
                    seconds[count] = second.order[bFrom + j]
                    count++
                }
            }
        }
        sortByGap(count)
        for (k in 0 until count) {
            if (gaps[k] >= limit()) break
            visit(firsts[k], seconds[k])
        }
    }

    private fun sortByGap(count: Int) {
        for (i in 1 until count) {
            val g = gaps[i]
            val f = firsts[i]
            val s = seconds[i]
            var j = i - 1
            while (j >= 0 && gaps[j] > g) {
                gaps[j + 1] = gaps[j]
                firsts[j + 1] = firsts[j]
                seconds[j + 1] = seconds[j]
                j--
            }
            gaps[j + 1] = g
            firsts[j + 1] = f
            seconds[j + 1] = s
        }
    }

    private fun placeNode(node: Int, out: DoubleArray, at: Int) {
        for (k in 0 until BoxTree.MOST) {
            val lo = second.nodeAt(node, k)
            val hi = second.nodeAt(node, BoxTree.MOST + k)
            work[k] = (lo + hi) / 2.0
            work[BoxTree.MOST + k] = (hi - lo) / 2.0
        }
        placeWork(out, at)
    }

    private fun placeItem(item: Int, out: DoubleArray, at: Int) {
        for (k in 0 until BoxTree.MOST) {
            val lo = second.itemAt(item, k)
            val hi = second.itemAt(item, BoxTree.MOST + k)
            work[k] = (lo + hi) / 2.0
            work[BoxTree.MOST + k] = (hi - lo) / 2.0
        }
        placeWork(out, at)
    }

    private fun placeWork(out: DoubleArray, at: Int) {
        placeAxis(into.row0, into.translation.x, out, at)
        placeAxis(into.row1, into.translation.y, out, at + 1)
        placeAxis(into.row2, into.translation.z, out, at + 2)
    }

    private fun placeAxis(row: Vec3, shift: Double, out: DoubleArray, at: Int) {
        val mid = row.x * work[0] + row.y * work[1] + row.z * work[2] + shift
        val reach = abs(row.x) * work[BoxTree.MOST] + abs(row.y) * work[BoxTree.MOST + 1] + abs(row.z) * work[BoxTree.MOST + 2]
        out[at] = mid - reach
        out[at + BoxTree.MOST] = mid + reach
    }

    private fun gapNode(node: Int, b: DoubleArray, at: Int): Double {
        val x = max(0.0, max(b[at] - first.nodeAt(node, BoxTree.MOST), first.nodeAt(node, 0) - b[at + BoxTree.MOST]))
        val y = max(0.0, max(b[at + 1] - first.nodeAt(node, BoxTree.MOST + 1), first.nodeAt(node, 1) - b[at + BoxTree.MOST + 1]))
        val z = max(0.0, max(b[at + 2] - first.nodeAt(node, BoxTree.MOST + 2), first.nodeAt(node, 2) - b[at + BoxTree.MOST + 2]))
        return sqrt(x * x + y * y + z * z)
    }

    private fun gapItem(item: Int, b: DoubleArray, at: Int): Double {
        val x = max(0.0, max(b[at] - first.itemAt(item, BoxTree.MOST), first.itemAt(item, 0) - b[at + BoxTree.MOST]))
        val y = max(0.0, max(b[at + 1] - first.itemAt(item, BoxTree.MOST + 1), first.itemAt(item, 1) - b[at + BoxTree.MOST + 1]))
        val z = max(0.0, max(b[at + 2] - first.itemAt(item, BoxTree.MOST + 2), first.itemAt(item, 2) - b[at + BoxTree.MOST + 2]))
        return sqrt(x * x + y * y + z * z)
    }

    private fun nodeDiagonalSq(node: Int): Double {
        val dx = first.nodeAt(node, BoxTree.MOST) - first.nodeAt(node, 0)
        val dy = first.nodeAt(node, BoxTree.MOST + 1) - first.nodeAt(node, 1)
        val dz = first.nodeAt(node, BoxTree.MOST + 2) - first.nodeAt(node, 2)
        return dx * dx + dy * dy + dz * dz
    }

    private fun diagonalSq(corners: DoubleArray, at: Int): Double {
        val dx = corners[at + BoxTree.MOST] - corners[at]
        val dy = corners[at + BoxTree.MOST + 1] - corners[at + 1]
        val dz = corners[at + BoxTree.MOST + 2] - corners[at + 2]
        return dx * dx + dy * dy + dz * dz
    }
}
