package dittocad.viewport

/**
 * Halves a run of boxes by their middles along one axis, as a tree of boxes is made: only the half each box falls in
 * matters, not their order within it, so the middle one is found in place (Hoare's selection) rather than every box
 * sorted at every level of the tree, and no number is boxed on the way.
 */
class Halving(private val lows: DoubleArray, private val highs: DoubleArray) {
    /**
     * Reorders the items [from] until [until] of [order], indices of boxes whose corners are [lows] and [highs] three by
     * three, so that those before the middle place have middles along [axis] no further than any after it.
     */
    fun halve(order: IntArray, from: Int, until: Int, axis: Int) {
        fun key(at: Int): Double = order[at].let { lows[it * AXES + axis] + highs[it * AXES + axis] }
        val middle = (from + until) / 2
        var low = from
        var high = until - 1
        while (low < high) {
            val pivot = key((low + high) ushr 1)
            var i = low
            var j = high
            while (i <= j) {
                while (key(i) < pivot) i++
                while (key(j) > pivot) j--
                if (i <= j) {
                    val swapped = order[i]
                    order[i] = order[j]
                    order[j] = swapped
                    i++
                    j--
                }
            }
            // Only the side holding the middle place is halved on.
            if (middle <= j) {
                high = j
            } else if (middle >= i) {
                low = i
            } else {
                return
            }
        }
    }

    private companion object {
        const val AXES = 3
    }
}
