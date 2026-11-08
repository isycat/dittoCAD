package dittocad.numbers

import kotlin.math.sqrt

/** The value as a [Long], or null when it does not fit in one. */
fun BigInt.toLongOrNull(): Long? = when {
    bitLength < Long.SIZE_BITS -> if (signum < 0) -magnitudeLong() else magnitudeLong()
    signum < 0 && bitLength == Long.SIZE_BITS && magnitudeLong() == Long.MIN_VALUE && magnitude.size == 2 -> Long.MIN_VALUE
    else -> null
}

/** The nearest [Double], ties to even, as for every exact-to-double conversion here; infinite beyond the largest double. */
fun BigInt.toDouble(): Double {
    val bits = bitLength
    if (bits < Long.SIZE_BITS) return (if (signum < 0) -magnitudeLong() else magnitudeLong()).toDouble()
    val shift = bits - ROUNDING_BITS
    val nearest = nearestDouble(shiftRightLimbs(magnitude, shift).let(::longOf), anyLowBitSet(magnitude, shift), shift)
    return if (signum < 0) -nearest else nearest
}

/** The greatest common divisor of the two magnitudes; zero only when both are zero. */
fun BigInt.gcd(other: BigInt): BigInt {
    var a = abs()
    var b = other.abs()
    while (!b.isZero) {
        if (a.bitLength < Long.SIZE_BITS && b.bitLength < Long.SIZE_BITS) return BigInt.of(gcd(a.magnitudeLong(), b.magnitudeLong()))
        val remainder = a % b
        a = b
        b = remainder
    }
    return a
}

/** This value raised to [exponent], which must not be negative. */
fun BigInt.pow(exponent: Int): BigInt {
    require(exponent >= 0) { "a negative power of an integer is not an integer" }
    var result = BigInt.ONE
    var base = this
    var remaining = exponent
    while (remaining > 0) {
        if (remaining and 1 == 1) result *= base
        remaining = remaining shr 1
        if (remaining > 0) base *= base
    }
    return result
}

/** The largest integer whose square is at most this value, which must not be negative. */
fun BigInt.isqrt(): BigInt {
    require(signum >= 0) { "the square root of a negative integer" }
    if (bitLength <= EXACT_DOUBLE_BITS) {
        val value = magnitudeLong()
        var root = sqrt(value.toDouble()).toLong()
        while (root * root > value) root--
        while ((root + 1) * (root + 1) <= value) root++
        return BigInt.of(root)
    }
    // A start at or above the root, from the leading bits, then Newton's steps down to it.
    val shift = (bitLength - EXACT_DOUBLE_BITS + 1) / 2 * 2
    var root = BigInt.of(sqrt((this shr shift).magnitudeLong().toDouble()).toLong() + 2) shl (shift / 2)
    while (true) {
        val next = (root + this / root) shr 1
        if (next >= root) return root
        root = next
    }
}

/** This value divided by 2^[bits] and rounded to the nearest integer, halves upward. */
internal fun BigInt.roundShr(bits: Int): BigInt = if (bits <= 0) this shl -bits else ((this shr (bits - 1)) + BigInt.ONE) shr 1

/** The lowest 64 bits of the magnitude. */
internal fun BigInt.magnitudeLong(): Long = longOf(magnitude)

private fun longOf(limbs: IntArray): Long = when (limbs.size) {
    0 -> 0L
    1 -> limbs[0].unsigned()
    else -> (limbs[1].unsigned() shl LIMB_BITS) or limbs[0].unsigned()
}

/**
 * The double nearest to (top + f)·2^exponent, ties to even, where f lies in [0, 1) and [inexact] says whether it is
 * above zero. [top] is positive, below 2^62, and has at least [ROUNDING_BITS] bits, so the rounding bits are all in it.
 */
internal fun nearestDouble(top: Long, inexact: Boolean, exponent: Int): Double {
    val highest = Long.SIZE_BITS - 1 - top.countLeadingZeroBits() + exponent
    if (highest > MAX_DOUBLE_EXPONENT) return Double.POSITIVE_INFINITY
    val drop = maxOf(highest - MANTISSA_BITS, MIN_SUBNORMAL_EXPONENT) - exponent
    if (drop >= SIGN_BIT) return 0.0
    val kept = top ushr drop
    val rest = top and ((1L shl drop) - 1)
    val half = 1L shl (drop - 1)
    val up = rest > half || (rest == half && (inexact || kept and 1L == 1L))
    return (if (up) kept + 1 else kept).toDouble() * powerOfTwo(exponent + drop)
}

/** 2^[exponent] as a double, for exponents from the smallest subnormal's to the largest finite one's. */
internal fun powerOfTwo(exponent: Int): Double = if (exponent >= MIN_NORMAL_EXPONENT) {
    Double.fromBits((exponent + EXPONENT_BIAS).toLong() shl MANTISSA_BITS)
} else {
    Double.fromBits(1L shl (exponent - MIN_SUBNORMAL_EXPONENT))
}

/** Bits a double's significand stores after its leading one. */
internal const val MANTISSA_BITS = 52

/** Bits a double holds integers exactly in. */
internal const val EXACT_DOUBLE_BITS = MANTISSA_BITS + 1

/** Bits taken for rounding to a double: the 53 of its significand, a rounding bit and one more. */
internal const val ROUNDING_BITS = EXACT_DOUBLE_BITS + 2

internal const val EXPONENT_BIAS = 1023
internal const val MAX_DOUBLE_EXPONENT = 1023
internal const val MIN_NORMAL_EXPONENT = -1022
internal const val MIN_SUBNORMAL_EXPONENT = -1074
