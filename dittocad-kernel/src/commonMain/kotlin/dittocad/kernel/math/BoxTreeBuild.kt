package dittocad.kernel.math

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Non-negative indices held in two bytes where every value fits, else in four. */
internal class PackedInts private constructor(private val small: CharArray?, private val large: IntArray?) {
    operator fun get(at: Int): Int {
        val few = small
        return if (few != null) few[at].code else checkNotNull(large)[at]
    }

    companion object {
        fun of(values: IntArray, limit: Int): PackedInts = if (limit <= Char.MAX_VALUE.code + 1) {
            PackedInts(CharArray(values.size) { values[it].toChar() }, null)
        } else {
            PackedInts(null, values)
        }
    }
}

/** Node and item bounds packed as either exact doubles or outward-rounded floats. */
internal class PackedBounds(
    val nodeBounds: DoubleArray?,
    val nodeFloatBounds: FloatArray?,
    val itemBounds: DoubleArray?,
    val itemFloatBounds: FloatArray?,
)

/** Item order, node first-item starts, and node right-child indices. */
internal class PackedIndex(val order: PackedInts, val firsts: PackedInts, val seconds: PackedInts)

/** Packed arrays produced by building a [BoxTree] in preorder. */
internal class BuiltTree(val nodeCount: Int, val bounds: PackedBounds, val index: PackedIndex, val nodeMost: DoubleArray?)

/** Where the items of leaf [node] end in [BoxTree.order]: where the node made after it starts. */
internal fun BoxTree.leafEnd(node: Int): Int = if (node + 1 < nodeCount) firsts[node + 1] else count

/** Coordinate [offset] (0..2 least, 3..5 most) of [node]'s box. */
internal fun BoxTree.nodeAt(node: Int, offset: Int): Double {
    val at = node * BoxTree.CORNER_NUMBERS + offset
    return nodeBounds?.get(at) ?: checkNotNull(nodeFloatBounds)[at].toDouble()
}

/** Coordinate [offset] (0..2 least, 3..5 most) of item [item] in tree order. */
internal fun BoxTree.itemAt(item: Int, offset: Int): Double {
    val at = item * BoxTree.CORNER_NUMBERS + offset
    return itemBounds?.get(at) ?: checkNotNull(itemFloatBounds)[at].toDouble()
}

/** [node]'s box as an [Aabb], made only where a caller's predicate asks for one. */
internal fun BoxTree.nodeBox(node: Int): Aabb = Aabb(
    nodeAt(node, 0),
    nodeAt(node, 1),
    nodeAt(node, 2),
    nodeAt(node, BoxTree.MOST),
    nodeAt(node, BoxTree.MOST + 1),
    nodeAt(node, BoxTree.MOST + 2),
)

/** Item [item]'s box as an [Aabb], made only where a caller's predicate asks for one. */
internal fun BoxTree.itemBox(item: Int): Aabb = Aabb(
    itemAt(item, 0),
    itemAt(item, 1),
    itemAt(item, 2),
    itemAt(item, BoxTree.MOST),
    itemAt(item, BoxTree.MOST + 1),
    itemAt(item, BoxTree.MOST + 2),
)

/** The box holding every box in this tree, or null where the tree is empty. */
internal val BoxTree.bounds: Aabb? get() = if (count == 0) null else nodeBox(0)

/** Builds an exact double-precision packed tree in preorder from [boxes]. */
internal fun buildDoubleTree(boxes: List<Aabb>, ceilings: DoubleArray?): BuiltTree {
    val count = boxes.size
    val nodeCount = if (count == 0) 0 else nodesFor(count, BoxTree.LEAF_SIZE)
    val nodeBounds = DoubleArray(nodeCount * BoxTree.CORNER_NUMBERS)
    val itemBounds = DoubleArray(count * BoxTree.CORNER_NUMBERS)
    val nodeMost = if (ceilings != null) DoubleArray(nodeCount) else null
    val indices = IntArray(count) { it }
    val firsts = IntArray(nodeCount)
    val seconds = IntArray(nodeCount)
    if (count > 0) {
        val out = DoubleArrays(indices, nodeBounds, itemBounds, nodeMost, firsts, seconds)
        DoubleTreeBuilder(boxes, ceilings, out).build(0, count)
    }
    return BuiltTree(
        nodeCount,
        PackedBounds(nodeBounds, nodeFloatBounds = null, itemBounds, itemFloatBounds = null),
        PackedIndex(PackedInts.of(indices, count), PackedInts.of(firsts, count), PackedInts.of(seconds, nodeCount)),
        nodeMost,
    )
}

/** Builds an outward-rounded single-precision packed tree in preorder from [lows] and [highs]. */
internal fun buildFloatTree(lows: DoubleArray, highs: DoubleArray): BuiltTree {
    val count = lows.size / BoxTree.MOST
    val nodeCount = if (count == 0) 0 else nodesFor(count, BoxTree.LEAF_SIZE)
    val nodeFloatBounds = FloatArray(nodeCount * BoxTree.CORNER_NUMBERS)
    val itemFloatBounds = FloatArray(count * BoxTree.CORNER_NUMBERS)
    val indices = IntArray(count) { it }
    val firsts = IntArray(nodeCount)
    val seconds = IntArray(nodeCount)
    if (count > 0) {
        val out = FloatArrays(indices, nodeFloatBounds, itemFloatBounds, firsts, seconds)
        FloatTreeBuilder(lows, highs, out).build(0, count)
    }
    return BuiltTree(
        nodeCount,
        PackedBounds(nodeBounds = null, nodeFloatBounds, itemBounds = null, itemFloatBounds),
        PackedIndex(PackedInts.of(indices, count), PackedInts.of(firsts, count), PackedInts.of(seconds, nodeCount)),
        nodeMost = null,
    )
}

private class DoubleArrays(
    val indices: IntArray,
    val bounds: DoubleArray,
    val corners: DoubleArray,
    val most: DoubleArray?,
    val firsts: IntArray,
    val seconds: IntArray,
)

private class DoubleTreeBuilder(private val boxes: List<Aabb>, private val ceilings: DoubleArray?, private val out: DoubleArrays) {
    private var grown = 0
    private val pivots = Random(boxes.size)

    fun build(from: Int, to: Int): Int {
        val node = grown++
        out.firsts[node] = from
        val at = node * BoxTree.CORNER_NUMBERS
        if (to - from <= BoxTree.LEAF_SIZE) {
            writeLeaf(from, to, at)
            out.most?.set(node, maxCeiling(from, to))
            return node
        }
        writeSplit(from, to, at)
        val axis = longestAxis(
            out.bounds[at + BoxTree.MOST] - out.bounds[at],
            out.bounds[at + BoxTree.MOST + 1] - out.bounds[at + 1],
            out.bounds[at + BoxTree.MOST + 2] - out.bounds[at + 2],
        )
        val half = from + (to - from) / 2
        part(from, to, axis)
        val low = build(from, half)
        val high = build(half, to)
        out.seconds[node] = high
        out.most?.let { it[node] = maxOf(it[low], it[high]) }
        return node
    }

    private fun writeLeaf(from: Int, to: Int, at: Int) {
        val first = boxes[out.indices[from]]
        var lx = first.minX
        var ly = first.minY
        var lz = first.minZ
        var hx = first.maxX
        var hy = first.maxY
        var hz = first.maxZ
        for (k in from until to) {
            val box = boxes[out.indices[k]]
            if (k > from) {
                lx = min(min(lx, box.minX), box.maxX)
                ly = min(min(ly, box.minY), box.maxY)
                lz = min(min(lz, box.minZ), box.maxZ)
                hx = max(max(hx, box.minX), box.maxX)
                hy = max(max(hy, box.minY), box.maxY)
                hz = max(max(hz, box.minZ), box.maxZ)
            }
            val slot = k * BoxTree.CORNER_NUMBERS
            out.corners[slot] = box.minX
            out.corners[slot + 1] = box.minY
            out.corners[slot + 2] = box.minZ
            out.corners[slot + BoxTree.MOST] = box.maxX
            out.corners[slot + BoxTree.MOST + 1] = box.maxY
            out.corners[slot + BoxTree.MOST + 2] = box.maxZ
        }
        out.bounds[at] = lx
        out.bounds[at + 1] = ly
        out.bounds[at + 2] = lz
        out.bounds[at + BoxTree.MOST] = hx
        out.bounds[at + BoxTree.MOST + 1] = hy
        out.bounds[at + BoxTree.MOST + 2] = hz
    }

    private fun writeSplit(from: Int, to: Int, at: Int) {
        var lx = Double.POSITIVE_INFINITY
        var ly = Double.POSITIVE_INFINITY
        var lz = Double.POSITIVE_INFINITY
        var hx = Double.NEGATIVE_INFINITY
        var hy = Double.NEGATIVE_INFINITY
        var hz = Double.NEGATIVE_INFINITY
        for (k in from until to) {
            val box = boxes[out.indices[k]]
            lx = min(lx, box.minX)
            ly = min(ly, box.minY)
            lz = min(lz, box.minZ)
            hx = max(hx, box.maxX)
            hy = max(hy, box.maxY)
            hz = max(hz, box.maxZ)
        }
        out.bounds[at] = lx
        out.bounds[at + 1] = ly
        out.bounds[at + 2] = lz
        out.bounds[at + BoxTree.MOST] = hx
        out.bounds[at + BoxTree.MOST + 1] = hy
        out.bounds[at + BoxTree.MOST + 2] = hz
    }

    private fun maxCeiling(from: Int, to: Int): Double {
        val values = checkNotNull(ceilings)
        val indices = out.indices
        var best = values[indices[from]]
        for (k in from + 1 until to) best = max(best, values[indices[k]])
        return best
    }

    private fun part(from: Int, to: Int, axis: Int) {
        val indices = out.indices
        val middle = from + (to - from) / 2
        var low = from
        var high = to - 1
        while (low < high) {
            BoxTreeWork.parted += high - low + 1
            val pivot = placeOf(boxes[indices[pivots.nextInt(low, high + 1)]], axis)
            var rising = low
            var falling = high
            while (rising <= falling) {
                while (placeOf(boxes[indices[rising]], axis) < pivot) rising++
                while (placeOf(boxes[indices[falling]], axis) > pivot) falling--
                if (rising <= falling) {
                    val temp = indices[rising]
                    indices[rising] = indices[falling]
                    indices[falling] = temp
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
}

private class FloatArrays(
    val indices: IntArray,
    val bounds: FloatArray,
    val corners: FloatArray,
    val firsts: IntArray,
    val seconds: IntArray,
)

private class FloatTreeBuilder(private val lows: DoubleArray, private val highs: DoubleArray, private val out: FloatArrays) {
    private var grown = 0
    private val pivots = Random(out.indices.size)

    fun build(from: Int, to: Int): Int {
        val node = grown++
        out.firsts[node] = from
        val at = node * BoxTree.CORNER_NUMBERS
        val axis = writeNode(from, to, at)
        if (to - from <= BoxTree.LEAF_SIZE) {
            writeItems(from, to)
            return node
        }
        val half = from + (to - from) / 2
        part(from, to, axis)
        build(from, half)
        out.seconds[node] = build(half, to)
        return node
    }

    private fun writeNode(from: Int, to: Int, at: Int): Int {
        var lx = Double.POSITIVE_INFINITY
        var ly = Double.POSITIVE_INFINITY
        var lz = Double.POSITIVE_INFINITY
        var hx = Double.NEGATIVE_INFINITY
        var hy = Double.NEGATIVE_INFINITY
        var hz = Double.NEGATIVE_INFINITY
        for (k in from until to) {
            val src = out.indices[k] * BoxTree.MOST
            lx = min(lx, lows[src])
            ly = min(ly, lows[src + 1])
            lz = min(lz, lows[src + 2])
            hx = max(hx, highs[src])
            hy = max(hy, highs[src + 1])
            hz = max(hz, highs[src + 2])
        }
        out.bounds[at] = floatBelow(lx)
        out.bounds[at + 1] = floatBelow(ly)
        out.bounds[at + 2] = floatBelow(lz)
        out.bounds[at + BoxTree.MOST] = floatAbove(hx)
        out.bounds[at + BoxTree.MOST + 1] = floatAbove(hy)
        out.bounds[at + BoxTree.MOST + 2] = floatAbove(hz)
        return longestAxis(hx - lx, hy - ly, hz - lz)
    }

    private fun writeItems(from: Int, to: Int) {
        for (k in from until to) {
            val src = out.indices[k] * BoxTree.MOST
            val slot = k * BoxTree.CORNER_NUMBERS
            out.corners[slot] = floatBelow(lows[src])
            out.corners[slot + 1] = floatBelow(lows[src + 1])
            out.corners[slot + 2] = floatBelow(lows[src + 2])
            out.corners[slot + BoxTree.MOST] = floatAbove(highs[src])
            out.corners[slot + BoxTree.MOST + 1] = floatAbove(highs[src + 1])
            out.corners[slot + BoxTree.MOST + 2] = floatAbove(highs[src + 2])
        }
    }

    private fun part(from: Int, to: Int, axis: Int) {
        val indices = out.indices
        val middle = from + (to - from) / 2
        var low = from
        var high = to - 1
        while (low < high) {
            BoxTreeWork.parted += high - low + 1
            val p = indices[pivots.nextInt(low, high + 1)] * BoxTree.MOST + axis
            val pivot = lows[p] + highs[p]
            var rising = low
            var falling = high
            while (rising <= falling) {
                while (lows[indices[rising] * BoxTree.MOST + axis] + highs[indices[rising] * BoxTree.MOST + axis] < pivot) rising++
                while (lows[indices[falling] * BoxTree.MOST + axis] + highs[indices[falling] * BoxTree.MOST + axis] > pivot) falling--
                if (rising <= falling) {
                    val temp = indices[rising]
                    indices[rising] = indices[falling]
                    indices[falling] = temp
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
}

/** How many nodes a tree of [count] items has, halved as the builders halve them. */
private fun nodesFor(count: Int, leaf: Int): Int =
    if (count <= leaf) 1 else 1 + nodesFor(count / 2, leaf) + nodesFor(count - count / 2, leaf)

private fun placeOf(box: Aabb, axis: Int): Double = when (axis) {
    0 -> box.minX + box.maxX
    1 -> box.minY + box.maxY
    else -> box.minZ + box.maxZ
}

private fun longestAxis(dx: Double, dy: Double, dz: Double): Int = when {
    dx >= dy && dx >= dz -> 0
    dy >= dz -> 1
    else -> 2
}

/** [value] in single precision, rounded down where it is not exact. */
private fun floatBelow(value: Double): Float = value.toFloat().let { if (it.toDouble() > value) -upFrom(-it) else it }

/** [value] in single precision, rounded up where it is not exact. */
private fun floatAbove(value: Double): Float = value.toFloat().let { if (it.toDouble() < value) upFrom(it) else it }

private fun upFrom(value: Float): Float = when {
    value == 0f -> Float.MIN_VALUE
    value > 0f -> Float.fromBits(value.toRawBits() + 1)
    else -> Float.fromBits(value.toRawBits() - 1)
}
