package dittocad.kernel.boolean

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree

/**
 * The pairs of [first] and [second] whose boxes overlap within [margin], in the order testing every pair would give:
 * by [first], then by [second]. Each list's boxes are put in a tree and the two trees walked together ([BoxTree.overlapping]),
 * so the work grows with the boxes and the pairs found, never with every pair, whichever way the boxes lie.
 */
internal fun <A, B> overlapping(first: List<A>, second: List<B>, margin: Double, boxOfFirst: (A) -> Aabb, boxOfSecond: (B) -> Aabb) =
    overlapping(first, second, margin, null, boxOfFirst, boxOfSecond)

/** As [overlapping], the boxes tested against each other counted in [work]. */
internal fun <A, B> overlapping(
    first: List<A>,
    second: List<B>,
    margin: Double,
    work: BoxTests?,
    boxOfFirst: (A) -> Aabb,
    boxOfSecond: (B) -> Aabb,
): List<Pair<A, B>> {
    if (first.isEmpty() || second.isEmpty()) return emptyList()
    val pairs = ArrayList<Long>()
    val tests = BoxTree(first.map(boxOfFirst)).overlapping(BoxTree(second.map(boxOfSecond)), margin) { a, b -> pairs += pairKey(a, b) }
    work?.let { it.count += tests }
    return pairs.sorted().map { first[(it shr PAIR_SHIFT).toInt()] to second[(it and PAIR_MASK).toInt()] }
}

private fun pairKey(first: Int, second: Int): Long = (first.toLong() shl PAIR_SHIFT) or second.toLong()

private const val PAIR_SHIFT = 32
private const val PAIR_MASK = 0xFFFFFFFFL

/** How many boxes were tested against each other to find the pairs: work, counted. */
internal class BoxTests {
    var count = 0L
}
