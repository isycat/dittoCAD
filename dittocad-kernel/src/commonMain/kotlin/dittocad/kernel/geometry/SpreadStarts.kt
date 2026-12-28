package dittocad.kernel.geometry

// The compressed tree keeps the first start at each parameter pair. A leaf is the inverted index of that start.
internal class SpreadStarts(private val alongU: List<Double>, private val alongV: List<Double>) {
    val owner = evaluatingThread()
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
