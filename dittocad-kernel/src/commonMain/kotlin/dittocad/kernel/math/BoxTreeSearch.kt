package dittocad.kernel.math

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Whether [hit] holds for any box in this tree holding [point] within [margin], with no list or closure allocated. */
internal fun BoxTree.anyHolding(point: Vec3, margin: Double, hit: IndexTest): Boolean =
    count > 0 && visitHolding(this, 0, point, margin, hit)

/** How many boxes in this tree whose x-span holds [x] satisfy [counted], with no list, vector or closure allocated. */
internal fun BoxTree.countHoldingX(x: Double, counted: IndexTest): Int = if (count > 0) visitCountX(this, 0, x, counted) else 0

/**
 * Whether [hit] holds for any box the segment from [origin] along unit [direction] for [length] passes within [margin]
 * of, tested directly against packed bounds with no boxes or lists allocated.
 */
internal fun BoxTree.anyMeeting(origin: Vec3, direction: Vec3, length: Double, margin: Double, hit: IndexTest): Boolean {
    if (count == 0) return false
    fun visit(node: Int): Boolean {
        if (!meetsNode(node, origin, direction, length, margin)) return false
        val right = seconds[node]
        if (right != 0) return visit(node + 1) || visit(right)
        val end = leafEnd(node)
        for (k in firsts[node] until end) {
            if (meetsItem(k, origin, direction, length, margin) && hit.of(order[k])) return true
        }
        return false
    }
    return visit(0)
}

/**
 * Sums [count] over every box in this tree that comes within [margin] of the plane through [point] with unit [normal],
 * tested directly against packed bounds with no boxes, vectors, lists or closures allocated.
 */
internal fun BoxTree.sumNearPlane(point: Vec3, normal: Vec3, margin: Double, count: IndexCount): Int {
    if (this.count == 0) return 0
    fun visit(node: Int): Int {
        if (!nodeNearPlane(this, node, point, normal, margin)) return 0
        val right = seconds[node]
        if (right != 0) return visit(node + 1) + visit(right)
        var total = 0
        val end = leafEnd(node)
        for (k in firsts[node] until end) {
            if (itemNearPlane(this, k, point, normal, margin)) total += count.of(order[k])
        }
        return total
    }
    return visit(0)
}

private fun BoxTree.meetsNode(node: Int, origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean {
    val lx = nodeAt(node, 0) - margin
    val ly = nodeAt(node, 1) - margin
    val lz = nodeAt(node, 2) - margin
    val hx = nodeAt(node, BoxTree.MOST) + margin
    val hy = nodeAt(node, BoxTree.MOST + 1) + margin
    val hz = nodeAt(node, BoxTree.MOST + 2) + margin
    if (missesAxis(origin.x, direction.x, lx, hx) ||
        missesAxis(origin.y, direction.y, ly, hy) ||
        missesAxis(origin.z, direction.z, lz, hz)
    ) {
        return false
    }
    val near = max(
        max(max(0.0, slab(origin.x, direction.x, lx, hx, true)), slab(origin.y, direction.y, ly, hy, true)),
        slab(origin.z, direction.z, lz, hz, true),
    )
    val far = min(
        min(min(length, slab(origin.x, direction.x, lx, hx, false)), slab(origin.y, direction.y, ly, hy, false)),
        slab(origin.z, direction.z, lz, hz, false),
    )
    return near <= far
}

private fun BoxTree.meetsItem(item: Int, origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean {
    val lx = itemAt(item, 0) - margin
    val ly = itemAt(item, 1) - margin
    val lz = itemAt(item, 2) - margin
    val hx = itemAt(item, BoxTree.MOST) + margin
    val hy = itemAt(item, BoxTree.MOST + 1) + margin
    val hz = itemAt(item, BoxTree.MOST + 2) + margin
    if (missesAxis(origin.x, direction.x, lx, hx) ||
        missesAxis(origin.y, direction.y, ly, hy) ||
        missesAxis(origin.z, direction.z, lz, hz)
    ) {
        return false
    }
    val near = max(
        max(max(0.0, slab(origin.x, direction.x, lx, hx, true)), slab(origin.y, direction.y, ly, hy, true)),
        slab(origin.z, direction.z, lz, hz, true),
    )
    val far = min(
        min(min(length, slab(origin.x, direction.x, lx, hx, false)), slab(origin.y, direction.y, ly, hy, false)),
        slab(origin.z, direction.z, lz, hz, false),
    )
    return near <= far
}

private fun missesAxis(at: Double, along: Double, low: Double, high: Double): Boolean = along == 0.0 && (at < low || at > high)

private fun visitHolding(tree: BoxTree, node: Int, point: Vec3, margin: Double, hit: IndexTest): Boolean {
    if (!nodeHolds(tree, node, point, margin)) return false
    val right = tree.seconds[node]
    if (right != 0) return visitHolding(tree, node + 1, point, margin, hit) || visitHolding(tree, right, point, margin, hit)
    val end = tree.leafEnd(node)
    for (k in tree.firsts[node] until end) {
        if (itemHolds(tree, k, point, margin) && hit.of(tree.order[k])) return true
    }
    return false
}

private fun nodeHolds(tree: BoxTree, node: Int, p: Vec3, margin: Double): Boolean {
    val inX = p.x >= tree.nodeAt(node, 0) - margin && p.x <= tree.nodeAt(node, BoxTree.MOST) + margin
    val inY = p.y >= tree.nodeAt(node, 1) - margin && p.y <= tree.nodeAt(node, BoxTree.MOST + 1) + margin
    val inZ = p.z >= tree.nodeAt(node, 2) - margin && p.z <= tree.nodeAt(node, BoxTree.MOST + 2) + margin
    return inX && inY && inZ
}

private fun itemHolds(tree: BoxTree, item: Int, p: Vec3, margin: Double): Boolean {
    val inX = p.x >= tree.itemAt(item, 0) - margin && p.x <= tree.itemAt(item, BoxTree.MOST) + margin
    val inY = p.y >= tree.itemAt(item, 1) - margin && p.y <= tree.itemAt(item, BoxTree.MOST + 1) + margin
    val inZ = p.z >= tree.itemAt(item, 2) - margin && p.z <= tree.itemAt(item, BoxTree.MOST + 2) + margin
    return inX && inY && inZ
}

private fun visitCountX(tree: BoxTree, node: Int, x: Double, counted: IndexTest): Int {
    if (x < tree.nodeAt(node, 0) || x > tree.nodeAt(node, BoxTree.MOST)) return 0
    val right = tree.seconds[node]
    if (right != 0) return visitCountX(tree, node + 1, x, counted) + visitCountX(tree, right, x, counted)
    var total = 0
    val end = tree.leafEnd(node)
    for (k in tree.firsts[node] until end) {
        if (x >= tree.itemAt(k, 0) && x <= tree.itemAt(k, BoxTree.MOST) && counted.of(tree.order[k])) total++
    }
    return total
}

private fun nodeNearPlane(tree: BoxTree, node: Int, point: Vec3, normal: Vec3, margin: Double): Boolean {
    val lx = tree.nodeAt(node, 0)
    val ly = tree.nodeAt(node, 1)
    val lz = tree.nodeAt(node, 2)
    val hx = tree.nodeAt(node, BoxTree.MOST)
    val hy = tree.nodeAt(node, BoxTree.MOST + 1)
    val hz = tree.nodeAt(node, BoxTree.MOST + 2)
    val reach = abs(normal.x) * ((hx - lx) / 2.0) + abs(normal.y) * ((hy - ly) / 2.0) + abs(normal.z) * ((hz - lz) / 2.0)
    val dist = ((lx + hx) / 2.0 - point.x) * normal.x +
        ((ly + hy) / 2.0 - point.y) * normal.y +
        ((lz + hz) / 2.0 - point.z) * normal.z
    return abs(dist) <= reach + margin
}

private fun itemNearPlane(tree: BoxTree, item: Int, point: Vec3, normal: Vec3, margin: Double): Boolean {
    val lx = tree.itemAt(item, 0)
    val ly = tree.itemAt(item, 1)
    val lz = tree.itemAt(item, 2)
    val hx = tree.itemAt(item, BoxTree.MOST)
    val hy = tree.itemAt(item, BoxTree.MOST + 1)
    val hz = tree.itemAt(item, BoxTree.MOST + 2)
    val reach = abs(normal.x) * ((hx - lx) / 2.0) + abs(normal.y) * ((hy - ly) / 2.0) + abs(normal.z) * ((hz - lz) / 2.0)
    val dist = ((lx + hx) / 2.0 - point.x) * normal.x +
        ((ly + hy) / 2.0 - point.y) * normal.y +
        ((lz + hz) / 2.0 - point.z) * normal.z
    return abs(dist) <= reach + margin
}
