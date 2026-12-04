package dittocad.viewport

/**
 * A tree's items in its leaves' order, each its index among those it was made from: in two bytes where every index
 * fits in them, as nearly all of a face's triangles and a body's corners do, and in four otherwise. Kept in four,
 * the RC buggy's triangle and sight trees held 6 MB of indices at rest (2026-12-03).
 */
class TreeOrder private constructor(private val small: CharArray?, private val large: IntArray?) {
    /** The index of the item at [at] in the tree's order. */
    operator fun get(at: Int): Int {
        val few = small
        return if (few != null) few[at].code else checkNotNull(large)[at]
    }

    companion object {
        /** [order], indices from zero, kept as small as they fit. */
        fun of(order: IntArray): TreeOrder = if (order.size <= Char.MAX_VALUE.code + 1) {
            TreeOrder(CharArray(order.size) { order[it].toChar() }, null)
        } else {
            TreeOrder(null, order)
        }
    }
}
