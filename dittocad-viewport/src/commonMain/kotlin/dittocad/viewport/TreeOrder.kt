package dittocad.viewport

/**
 * A tree's items or node indices, each in two bytes where every value fits in them, as nearly all of a face's triangles
 * and a body's corners do, and in four otherwise. Kept in four, the RC buggy's triangle and sight trees held 6 MB of
 * indices at rest (2026-12-03).
 */
class TreeOrder private constructor(private val small: CharArray?, private val large: IntArray?) {
    /** The index at [at]. */
    operator fun get(at: Int): Int {
        val few = small
        return if (few != null) few[at].code else checkNotNull(large)[at]
    }

    companion object {
        /** [order], indices from zero, kept as small as they fit. */
        fun of(order: IntArray): TreeOrder = ofValues(order, order.size)

        /** Non-negative [values] strictly below [limit], kept in two bytes where [limit] fits in them, else in four. */
        fun ofValues(values: IntArray, limit: Int): TreeOrder = if (limit <= Char.MAX_VALUE.code + 1) {
            TreeOrder(CharArray(values.size) { values[it].toChar() }, null)
        } else {
            TreeOrder(null, values)
        }
    }
}
