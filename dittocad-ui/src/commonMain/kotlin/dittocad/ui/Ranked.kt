package dittocad.ui

import dittocad.viewport.Work
import kotlin.math.abs

/** How far above an item's bound its score may round: bounds and scores add the same terms in other orders. */
internal const val SCORE_ROUNDING = 1e-9

/**
 * The first of [items] with the highest [score], as `items.maxByOrNull(score)` finds it, with as few items scored as
 * that answer allows. [bound] says, cheaply, the most an item's score could be: what costs in a score, such as asking
 * whether a point is seen, is counted at its best. Items are scored from the highest bound down, and none is scored
 * once the best score found beats every bound left.
 *
 * Choosing where a size goes asked each of its places whether it is seen, a ray cast through the model each, on every
 * frame the view turned: a shell's thickness every corner of its walls, a draft's angle every point of its faces.
 */
internal inline fun <T> bestScored(items: List<T>, bound: (T) -> Double, score: (T) -> Double): T? =
    bestScoring(items, bound) { item, _ -> score(item) }

/**
 * [bestScored], with [score] told the best score found so far, which it must beat: where what it has asked of the
 * model already shows it cannot, it may answer any score below that best, [beaten], and ask no more.
 */
internal inline fun <T> bestScoring(items: List<T>, bound: (T) -> Double, score: (T, Double) -> Double): T? {
    if (items.size <= 1) return items.firstOrNull()
    val bounds = DoubleArray(items.size) { roundedUp(bound(items[it])) }
    val asked = BooleanArray(items.size)
    var best = -1
    var bestScore = Double.NEGATIVE_INFINITY
    // An item whose bound is not a number is never passed over: such a bound orders first.
    while (true) {
        val index = highestLeft(bounds, asked)
        if (index < 0 || (best >= 0 && bounds[index] < bestScore)) break
        asked[index] = true
        placesScored.add()
        val scored = score(items[index], bestScore)
        if (scored.isNaN()) return items.maxByOrNull { score(it, Double.NEGATIVE_INFINITY) }
        if (outscores(scored, index, bestScore, best)) {
            best = index
            bestScore = scored
        }
    }
    return items[best]
}

/** [bound] raised by as much as adding the same terms in another order may round it. */
internal fun roundedUp(bound: Double): Double = bound + SCORE_ROUNDING * (1.0 + abs(bound))

/**
 * The place of the highest of [bounds] not yet [scored], the earlier of equal ones, a bound that is not a number above
 * all; -1 where all are scored. Asked once for each item scored, which is a few: no list of every place is sorted.
 */
internal fun highestLeft(bounds: DoubleArray, scored: BooleanArray): Int {
    var highest = -1
    for (index in bounds.indices) {
        if (!scored[index] && (highest < 0 || bounds[index].compareTo(bounds[highest]) > 0)) highest = index
    }
    return highest
}

/** Whether item [index], scoring [scored], is the best so far over item [best] (-1: none yet) of [bestScore]. */
internal fun outscores(scored: Double, index: Int, bestScore: Double, best: Int): Boolean =
    best < 0 || scored > bestScore || (scored == bestScore && index < best)

/**
 * Whether a score of at most [atMost] cannot beat [best]: what a [bestScoring] score may stop at, its rounding allowed.
 */
internal fun beaten(atMost: Double, best: Double): Boolean = roundedUp(atMost) < best

/** How many places of sizes have been scored since the start: a few a frame, however many places a size has. */
internal val placesScored = Work()
