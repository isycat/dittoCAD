package dittocad.kernel.boolean

import dittocad.kernel.math.Aabb

/**
 * The pairs of [first] and [second] whose boxes overlap within [margin], in the order testing every pair would give:
 * by [first], then by [second]. The boxes are swept along x, each met only by those still open across its lowest x, so
 * the work grows with the boxes and the pairs found rather than with every pair: with the boxes that reach the others'
 * at all, which alone are swept.
 */
internal fun <A, B> overlapping(
    first: List<A>,
    second: List<B>,
    margin: Double,
    boxOfFirst: (A) -> Aabb,
    boxOfSecond: (B) -> Aabb,
): List<Pair<A, B>> {
    if (first.isEmpty() || second.isEmpty()) return emptyList()
    val firstBoxes = first.map(boxOfFirst)
    val secondBoxes = second.map(boxOfSecond)
    val boxOf = { index: Int, isFirst: Boolean -> if (isFirst) firstBoxes[index] else secondBoxes[index] }
    // A box clear of all the others' together meets none of them: a small solid against a large one sweeps few of its boxes.
    val (allFirst, allSecond) = firstBoxes.reduce(Aabb::union) to secondBoxes.reduce(Aabb::union)
    val events = (
        first.indices.filter { firstBoxes[it].overlaps(allSecond, margin) }.map { it to true } +
            second.indices.filter { secondBoxes[it].overlaps(allFirst, margin) }.map { it to false }
        ).sortedBy { (index, isFirst) -> boxOf(index, isFirst).min.x }
    val open = mapOf(true to ArrayList<Int>(), false to ArrayList())
    val pairs = ArrayList<Long>()
    for ((index, isFirst) in events) {
        val box = boxOf(index, isFirst)
        val across = open.getValue(!isFirst)
        across.removeAll { boxOf(it, !isFirst).max.x < box.min.x - margin }
        across.filter { box.overlaps(boxOf(it, !isFirst), margin) }.forEach { other ->
            pairs += if (isFirst) pairKey(index, other) else pairKey(other, index)
        }
        open.getValue(isFirst) += index
    }
    return pairs.sorted().map { first[(it shr PAIR_SHIFT).toInt()] to second[(it and PAIR_MASK).toInt()] }
}

private fun pairKey(first: Int, second: Int): Long = (first.toLong() shl PAIR_SHIFT) or second.toLong()

private const val PAIR_SHIFT = 32
private const val PAIR_MASK = 0xFFFFFFFFL
