package dittocad.kernel.boolean

import dittocad.kernel.math.Aabb

/**
 * The pairs of [first] and [second] whose boxes overlap within [margin], in the order testing every pair would give:
 * by [first], then by [second]. The boxes are swept along x, each met only by those still open across its lowest x, so
 * the work grows with the boxes and the pairs found rather than with every pair.
 */
internal fun <A, B> overlapping(
    first: List<A>,
    second: List<B>,
    margin: Double,
    boxOfFirst: (A) -> Aabb,
    boxOfSecond: (B) -> Aabb,
): List<Pair<A, B>> {
    val firstBoxes = first.map(boxOfFirst)
    val secondBoxes = second.map(boxOfSecond)
    val boxOf = { index: Int, isFirst: Boolean -> if (isFirst) firstBoxes[index] else secondBoxes[index] }
    val events = (
        first.indices.map {
            it to true
        } + second.indices.map { it to false }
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
