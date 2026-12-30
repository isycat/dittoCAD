package dittocad.kernel.math

import kotlin.math.abs
import kotlin.math.max

/** A tree position, asked without constructing the box it holds. */
internal fun interface PackedBoxTest {
    fun accepts(node: Boolean, index: Int): Boolean
}

/** As [BoxTree.where], with [near] reading the packed node or item. */
internal fun BoxTree.wherePacked(near: PackedBoxTest): List<Int> {
    if (count == 0) return emptyList()
    val hits = BoxTree.Hits()
    visitPacked(0, near, hits)
    return hits.sorted()
}

private fun BoxTree.visitPacked(node: Int, near: PackedBoxTest, hits: BoxTree.Hits) {
    if (!near.accepts(true, node)) return
    val right = seconds[node]
    if (right == 0) {
        for (k in firsts[node] until leafEnd(node)) if (near.accepts(false, k)) hits.add(order[k])
    } else {
        visitPacked(node + 1, near, hits)
        visitPacked(right, near, hits)
    }
}

/** A box's center and how far it reaches from there along a normal. */
internal fun interface ProjectionTest {
    fun accepts(x: Double, y: Double, z: Double, reach: Double): Boolean
}

/** As [BoxTree.where], for a plane test on the center and the projected half width. */
internal fun BoxTree.whereProjected(normal: Vec3, near: ProjectionTest): List<Int> {
    val half = 0.5
    val ax = abs(normal.x) * half
    val ay = abs(normal.y) * half
    val az = abs(normal.z) * half
    return wherePacked { node, index ->
        val at = index * BoxTree.CORNER_NUMBERS
        val doubles = if (node) nodeBounds else itemBounds
        val lx: Double
        val ly: Double
        val lz: Double
        val hx: Double
        val hy: Double
        val hz: Double
        if (doubles != null) {
            lx = doubles[at]
            ly = doubles[at + 1]
            lz = doubles[at + 2]
            hx = doubles[at + BoxTree.MOST]
            hy = doubles[at + BoxTree.MOST + 1]
            hz = doubles[at + BoxTree.MOST + 2]
        } else {
            val floats = checkNotNull(if (node) nodeFloatBounds else itemFloatBounds)
            lx = floats[at].toDouble()
            ly = floats[at + 1].toDouble()
            lz = floats[at + 2].toDouble()
            hx = floats[at + BoxTree.MOST].toDouble()
            hy = floats[at + BoxTree.MOST + 1].toDouble()
            hz = floats[at + BoxTree.MOST + 2].toDouble()
        }
        val reach = ax * (hx - lx) + ay * (hy - ly) + az * (hz - lz)
        near.accepts((lx + hx) * half, (ly + hy) * half, (lz + hz) * half, reach)
    }
}

/** As [BoxTree.where], for every item whose box lies strictly nearer than [limit] to [box]. */
internal fun BoxTree.whereWithin(box: Aabb, limit: Double): List<Int> {
    if (count == 0 || limit <= 0.0) return emptyList()
    val limitSq = limit * limit
    val minX = box.minX
    val minY = box.minY
    val minZ = box.minZ
    val maxX = box.maxX
    val maxY = box.maxY
    val maxZ = box.maxZ
    return wherePacked { node, index ->
        val at = index * BoxTree.CORNER_NUMBERS
        val doubles = if (node) nodeBounds else itemBounds
        val dx: Double
        val dy: Double
        val dz: Double
        if (doubles != null) {
            dx = max(0.0, max(doubles[at] - maxX, minX - doubles[at + BoxTree.MOST]))
            dy = max(0.0, max(doubles[at + 1] - maxY, minY - doubles[at + BoxTree.MOST + 1]))
            dz = max(0.0, max(doubles[at + 2] - maxZ, minZ - doubles[at + BoxTree.MOST + 2]))
        } else {
            val floats = checkNotNull(if (node) nodeFloatBounds else itemFloatBounds)
            dx = max(0.0, max(floats[at].toDouble() - maxX, minX - floats[at + BoxTree.MOST].toDouble()))
            dy = max(0.0, max(floats[at + 1].toDouble() - maxY, minY - floats[at + BoxTree.MOST + 1].toDouble()))
            dz = max(0.0, max(floats[at + 2].toDouble() - maxZ, minZ - floats[at + BoxTree.MOST + 2].toDouble()))
        }
        dx * dx + dy * dy + dz * dz < limitSq
    }
}
