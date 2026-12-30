package dittocad.kernel.boolean

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree

/**
 * The pairs of [first] and [second] whose boxes overlap within [margin], in the order testing every pair would give:
 * by [first], then by [second]. Each list's boxes are put in a tree and the two trees walked together ([BoxTree.overlapping]),
 * so the work grows with the boxes and the pairs found, never with every pair, whichever way the boxes lie. Given [work],
 * the boxes tested against each other are counted in it. Only pairs passing [keep] enter the sort.
 */
internal fun <A, B> overlapping(
    first: List<A>,
    second: List<B>,
    margin: Double,
    boxOfFirst: (A) -> Aabb,
    boxOfSecond: (B) -> Aabb,
    work: BoxTests? = null,
    keep: (A, B) -> Boolean = { _, _ -> true },
): List<Pair<A, B>> = when {
    first.isEmpty() || second.isEmpty() -> emptyList()
    first.size == 1 -> overlappingSingleFirst(first[0], boxOfFirst(first[0]), second, margin, boxOfSecond, work, keep)
    second.size == 1 -> overlappingSingleSecond(first, second[0], boxOfSecond(second[0]), margin, boxOfFirst, work, keep)
    else -> overlappingTrees(first, BoxTree(first.map(boxOfFirst)), second, BoxTree(second.map(boxOfSecond)), margin, work, keep)
}

/** As [overlapping], walking prebuilt [firstTree] and [secondTree] without building either tree anew. */
internal fun <A, B> overlappingTrees(
    first: List<A>,
    firstTree: BoxTree,
    second: List<B>,
    secondTree: BoxTree,
    margin: Double,
    work: BoxTests? = null,
    keep: (A, B) -> Boolean = { _, _ -> true },
): List<Pair<A, B>> {
    if (first.isEmpty() || second.isEmpty()) return emptyList()
    val keys = Keys()
    val tests = firstTree.overlapping(secondTree, margin) { a, b ->
        if (keep(first[a], second[b])) keys.add(pairKey(a, b))
        false
    }
    work?.let { it.count += tests }
    val sorted = keys.sorted()
    return List(sorted.size) { first[(sorted[it] shr PAIR_SHIFT).toInt()] to second[(sorted[it] and PAIR_MASK).toInt()] }
}

private fun <A, B> overlappingSingleFirst(
    item: A,
    box: Aabb,
    second: List<B>,
    margin: Double,
    boxOfSecond: (B) -> Aabb,
    work: BoxTests? = null,
    keep: (A, B) -> Boolean = { _, _ -> true },
): List<Pair<A, B>> {
    work?.let { it.count += second.size }
    val out = ArrayList<Pair<A, B>>()
    for (other in second) {
        if (box.overlaps(boxOfSecond(other), margin) && keep(item, other)) out += item to other
    }
    return out
}

private fun <A, B> overlappingSingleSecond(
    first: List<A>,
    item: B,
    box: Aabb,
    margin: Double,
    boxOfFirst: (A) -> Aabb,
    work: BoxTests? = null,
    keep: (A, B) -> Boolean = { _, _ -> true },
): List<Pair<A, B>> {
    work?.let { it.count += first.size }
    val out = ArrayList<Pair<A, B>>()
    for (other in first) {
        if (boxOfFirst(other).overlaps(box, margin) && keep(other, item)) out += other to item
    }
    return out
}

/** The pairs' keys as they are found, kept as numbers: a list of them boxed each one. */
private class Keys {
    private var held = LongArray(1)
    private var count = 0

    fun add(key: Long) {
        if (count == held.size) held = held.copyOf(2 * count)
        held[count++] = key
    }

    fun sorted(): LongArray = held.copyOf(count).also { it.sort() }
}

private fun pairKey(first: Int, second: Int): Long = (first.toLong() shl PAIR_SHIFT) or second.toLong()

private const val PAIR_SHIFT = 32
private const val PAIR_MASK = 0xFFFFFFFFL

/** How many boxes were tested against each other to find the pairs: work, counted. */
internal class BoxTests {
    var count = 0L
}
