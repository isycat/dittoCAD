package dittocad.exchange.step

/**
 * The double nearest a decimal written with more digits than a double holds, worked out in whole numbers, so it is the
 * same double on every platform: a platform's own reading of such text is not the nearest everywhere.
 */
internal object Decimals {
    /**
     * The double nearest [digits] over ten to the [places], rounded once, to even on a tie; null where the digits are
     * to be multiplied, or divided by more than a Long holds, which is left to the platform.
     */
    fun over(digits: Long, places: Int): Double? = when {
        digits < 0 || places < 0 || places > FIVES.lastIndex -> null
        places == 0 -> digits.toDouble()
        else -> quotient(digits, FIVES[places], -places)
    }

    /**
     * [digits] over [by], times two to the [exponent]. Bits of the quotient are brought down, as many at a time as
     * leave the remainder a Long, until it has two more than a double holds or nothing is left over.
     */
    private fun quotient(digits: Long, by: Long, exponent: Int): Double {
        var whole = digits / by
        var left = digits % by
        var shifted = 0
        while (left != 0L && whole < ENOUGH) {
            val step = minOf(left.countLeadingZeroBits() - 1, whole.countLeadingZeroBits() - ENOUGH_ROOM)
            left = left shl step
            whole = (whole shl step) or (left / by)
            left %= by
            shifted += step
        }
        return rounded(whole, left != 0L, exponent - shifted)
    }

    /** [whole], and something under one besides where there is [more], times two to the [exponent]: the nearest double. */
    private fun rounded(whole: Long, more: Boolean, exponent: Int): Double {
        val drop = Long.SIZE_BITS - whole.countLeadingZeroBits() - MANTISSA_BITS
        if (drop <= 0) return whole.toDouble() * twoTo(exponent)
        val kept = whole ushr drop
        val rest = whole and ((1L shl drop) - 1)
        val half = 1L shl (drop - 1)
        val up = rest > half || (rest == half && (more || kept and 1L == 1L))
        return (if (up) kept + 1 else kept).toDouble() * twoTo(exponent + drop)
    }

    /** Two to the [power], exactly, for a power within a double's own. */
    private fun twoTo(power: Int): Double = Double.fromBits((power + EXPONENT_BIAS).toLong() shl MANTISSA_BITS - 1)

    /** The bits of a double's mantissa, its leading one among them. */
    private const val MANTISSA_BITS = 53
    private const val EXPONENT_BIAS = 1023

    /** A quotient of two bits more than a double's mantissa says which way it rounds, with whether anything is left over. */
    private const val ENOUGH = 1L shl MANTISSA_BITS + 1

    /** The leading zero bits of a Long that has that many bits. */
    private const val ENOUGH_ROOM = Long.SIZE_BITS - MANTISSA_BITS - 2
    private const val FIVE = 5L

    /** The powers of five whose remainders a Long holds twice over: 1 to five to the twenty-sixth. */
    private val FIVES = LongArray(27).also { fives -> fives.indices.forEach { fives[it] = if (it == 0) 1L else fives[it - 1] * FIVE } }
}
