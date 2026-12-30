package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import kotlin.math.abs

// The compressed tree keeps the first start at each parameter pair. A leaf is the inverted index of that start.
internal class SpreadStarts(private val alongU: List<Double>, private val alongV: List<Double>) {
    val owner = evaluatingThread()
    val record = DipRecord()
    private var rows = IntArray(0)
    private var columns = IntArray(0)
    private var bounds = DoubleArray(0)
    private var split = IntArray(0)
    private var zero = IntArray(0)
    private var one = IntArray(0)
    private var heap = IntArray(0)
    private var root = 0
    private var size = 0

    fun clear() {
        size = 0
        record.clear()
    }

    private fun grow() {
        val capacity = maxOf(1, size * 2)
        rows = rows.copyOf(capacity)
        columns = columns.copyOf(capacity)
        bounds = bounds.copyOf(capacity)
        split = split.copyOf(capacity)
        zero = zero.copyOf(capacity)
        one = one.copyOf(capacity)
        heap = IntArray(capacity)
    }

    fun row(index: Int): Int = rows[index]

    fun column(index: Int): Int = columns[index]

    fun least(index: Int): Double = bounds[index]

    fun add(i: Int, j: Int, least: Double) {
        if (size == 0) {
            if (rows.isEmpty()) grow()
            root = size.inv()
        } else {
            val u = alongU[i].toBits()
            val v = alongV[j].toBits()
            var node = root
            while (node >= 0) node = child(node, u, v)
            val index = node.inv()
            val a = u xor alongU[rows[index]].toBits()
            val b = v xor alongV[columns[index]].toBits()
            if (a == 0L && b == 0L) return
            val bit = if (a != 0L) a.countLeadingZeroBits() else Long.SIZE_BITS + b.countLeadingZeroBits()
            if (size == rows.size) grow()
            insert(u, v, bit)
        }
        rows[size] = i
        columns[size] = j
        bounds[size] = least
        size++
    }

    private fun isOne(bit: Int, u: Long, v: Long): Boolean =
        if (bit < Long.SIZE_BITS) (u shl bit) < 0L else (v shl (bit - Long.SIZE_BITS)) < 0L

    private fun child(node: Int, u: Long, v: Long): Int = if (isOne(split[node], u, v)) one[node] else zero[node]

    private fun insert(u: Long, v: Long, bit: Int) {
        var node = root
        var parent = -1
        while (node >= 0 && split[node] < bit) {
            parent = node
            node = child(node, u, v)
        }
        val branch = size - 1
        split[branch] = bit
        val right = isOne(bit, u, v)
        zero[branch] = if (right) node else size.inv()
        one[branch] = if (right) size.inv() else node
        when {
            parent < 0 -> root = branch
            zero[parent] == node -> zero[parent] = branch
            else -> one[parent] = branch
        }
    }

    fun order() {
        for (i in 0 until size) heap[i] = i
        for (i in size / 2 - 1 downTo 0) sink(i)
    }

    private fun before(a: Int, b: Int): Boolean {
        val order = bounds[a].compareTo(bounds[b])
        return order < 0 || (order == 0 && a < b)
    }

    private fun sink(start: Int) {
        var i = start
        val moved = heap[i]
        while (i < size / 2) {
            val left = 2 * i + 1
            val right = left + 1
            val child = if (right < size && before(heap[right], heap[left])) right else left
            if (before(moved, heap[child])) break
            heap[i] = heap[child]
            i = child
        }
        heap[i] = moved
    }

    fun takeBefore(gap: Double): Int {
        if (size == 0 || bounds[heap[0]] >= gap) return -1
        val first = heap[0]
        size--
        heap[0] = heap[size]
        sink(0)
        return first
    }
}

/**
 * Primitive tables of searched points and tried dips for one dip-search run, reused with [SpreadStarts] on its owning
 * thread so each candidate start and search leaves no [Dip], [Pair] or list behind.
 */
internal class DipRecord {
    var headU = Double.NaN
    var headV = Double.NaN
    private var searchedU = DoubleArray(0)
    private var searchedV = DoubleArray(0)
    private var searchedGap = DoubleArray(0)
    private var searchedCount = 0
    private var triedU = DoubleArray(0)
    private var triedV = DoubleArray(0)
    private var triedHeadU = DoubleArray(0)
    private var triedHeadV = DoubleArray(0)
    private var triedCount = 0

    fun clear() {
        searchedCount = 0
        triedCount = 0
    }

    fun addSearched(u: Double, v: Double, gap: Double) {
        if (searchedCount == searchedU.size) {
            val capacity = maxOf(1, searchedCount * 2)
            searchedU = searchedU.copyOf(capacity)
            searchedV = searchedV.copyOf(capacity)
            searchedGap = searchedGap.copyOf(capacity)
        }
        searchedU[searchedCount] = u
        searchedV[searchedCount] = v
        searchedGap[searchedCount] = gap
        searchedCount++
    }

    fun bestIndex(): Int {
        var best = 0
        var bestGap = searchedGap[0]
        for (k in 1 until searchedCount) {
            if (searchedGap[k].compareTo(bestGap) < 0) {
                best = k
                bestGap = searchedGap[k]
            }
        }
        return best
    }

    fun searchedAt(index: Int): Vec2 = Vec2(searchedU[index], searchedV[index])

    fun addTried(u: Double, v: Double) {
        if (triedCount == triedU.size) {
            val capacity = maxOf(1, triedCount * 2)
            triedU = triedU.copyOf(capacity)
            triedV = triedV.copyOf(capacity)
            triedHeadU = triedHeadU.copyOf(capacity)
            triedHeadV = triedHeadV.copyOf(capacity)
        }
        triedU[triedCount] = u
        triedV[triedCount] = v
        triedHeadU[triedCount] = headU
        triedHeadV[triedCount] = headV
        triedCount++
    }

    fun seed(first: Vec2, firstGap: Double, others: List<Vec2>, gapOf: (Vec2) -> Double): Double {
        addSearched(first.x, first.y, firstGap)
        var nearest = firstGap
        for (k in others.indices) {
            val other = others[k]
            val gap = gapOf(other)
            addSearched(other.x, other.y, gap)
            nearest = minOf(nearest, gap)
        }
        return nearest
    }

    fun isRedundant(u: Double, v: Double, alongU: Basis, alongV: Basis): Boolean =
        comesToAnySearched(u, v, alongU, alongV) || besidesAnyTried(u, v, alongU, alongV)

    private fun comesToAnySearched(u: Double, v: Double, alongU: Basis, alongV: Basis): Boolean {
        val straightU = alongU.degree == 1
        val straightV = alongV.degree == 1
        val reachU = alongU.reach
        val reachV = alongV.reach
        for (k in 0 until searchedCount) {
            val nearU = straightU || headsNear(searchedU[k], headU, u, reachU)
            val nearV = straightV || headsNear(searchedV[k], headV, v, reachV)
            if (nearU && nearV) return true
        }
        return false
    }

    private fun besidesAnyTried(u: Double, v: Double, alongU: Basis, alongV: Basis): Boolean {
        val straightU = alongU.degree == 1
        val straightV = alongV.degree == 1
        val reachU = alongU.reach
        val reachV = alongV.reach
        for (k in 0 until triedCount) {
            val close = abs(triedU[k] - u) <= reachU && abs(triedV[k] - v) <= reachV
            if (!close) continue
            val nearU = straightU || headsNear(triedHeadU[k], headU, u, reachU)
            val nearV = straightV || headsNear(triedHeadV[k], headV, v, reachV)
            if (nearU && nearV) return true
        }
        return false
    }
}
