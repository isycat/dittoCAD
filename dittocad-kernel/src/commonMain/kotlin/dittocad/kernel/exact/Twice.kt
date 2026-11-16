package dittocad.kernel.exact

/**
 * A number held as two doubles, the second what the first rounds away: twice a double's digits. The difference of two
 * doubles is held exactly; a sum is within 3 and a product within 7 squares of a double's rounding (2^-53) of what it
 * stands for (Joldes, Muller and Popescu 2017, the accurate sum and the product without a fused multiply). Where a
 * sign is too close for doubles to tell and seldom nothing, this tells it without an expansion's arrays.
 */
internal class Twice(val high: Double, val low: Double) {
    operator fun plus(other: Twice): Twice {
        val highs = high + other.high
        val lows = low + other.low
        val middle = sumError(high, other.high, highs) + lows
        val first = highs + middle
        val rest = sumError(low, other.low, lows) + (middle - (first - highs))
        val sum = first + rest
        return Twice(sum, rest - (sum - first))
    }

    operator fun minus(other: Twice): Twice = this + Twice(-other.high, -other.low)

    operator fun times(other: Twice): Twice {
        val highs = high * other.high
        val rest = productError(high, other.high, highs) + (high * other.low + low * other.high)
        val product = highs + rest
        return Twice(product, rest - (product - highs))
    }

    companion object {
        /** [a] less [b], exactly. */
        fun difference(a: Double, b: Double): Twice = (a - b).let { Twice(it, sumError(a, -b, it)) }
    }
}

/** The exact rounding error of `a + b`, given `sum = a + b`. */
internal fun sumError(a: Double, b: Double, sum: Double): Double {
    val bVirtual = sum - a
    val aVirtual = sum - bVirtual
    return (a - aVirtual) + (b - bVirtual)
}

/** The exact rounding error of `a * b`, given `product = a * b`. */
internal fun productError(a: Double, b: Double, product: Double): Double {
    val aSplit = SPLITTER * a
    val aHigh = aSplit - (aSplit - a)
    val aLow = a - aHigh
    val bSplit = SPLITTER * b
    val bHigh = bSplit - (bSplit - b)
    val bLow = b - bHigh
    val error1 = product - aHigh * bHigh
    val error2 = error1 - aLow * bHigh
    val error3 = error2 - aHigh * bLow
    return aLow * bLow - error3
}

private const val SPLITTER = 134217729.0 // 2^27 + 1
