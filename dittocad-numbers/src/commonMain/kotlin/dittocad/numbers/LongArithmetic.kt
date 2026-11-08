package dittocad.numbers

/**
 * The greatest common divisor of two values that are not negative; zero for two zeros. One division first brings the
 * larger below the smaller, so Stein's binary steps after it run over the smaller one's bits only.
 */
internal fun gcd(a: Long, b: Long): Long = when {
    a == 0L -> b
    b == 0L -> a
    a >= b -> binaryGcd(b, a % b)
    else -> binaryGcd(a, b % a)
}

/** Stein's binary algorithm, for [a] above zero and [b] not negative. */
private fun binaryGcd(a: Long, b: Long): Long {
    if (b == 0L) return a
    val shift = (a or b).countTrailingZeroBits()
    var x = a shr a.countTrailingZeroBits()
    var y = b
    while (y != 0L) {
        y = y shr y.countTrailingZeroBits()
        if (x > y) {
            val swap = x
            x = y
            y = swap
        }
        y -= x
    }
    return x shl shift
}

/** Whether [x]·[y] fits in a [Long]; values that fit in an [Int] are told apart without a wide product. */
internal fun productFits(x: Long, y: Long): Boolean =
    (x.toInt().toLong() == x && y.toInt().toLong() == y) || multiplyHigh(x, y) == (x * y) shr SIGN_BIT

/** Whether [sum], computed as [x] + [y], did not overflow. */
internal fun sumFits(x: Long, y: Long, sum: Long): Boolean = (x xor sum) and (y xor sum) >= 0

/** The high 64 bits of the 128-bit product of two signed values, from their 32-bit halves. */
internal fun multiplyHigh(x: Long, y: Long): Long {
    val x1 = x shr LIMB_BITS
    val x0 = x and LIMB_MASK
    val y1 = y shr LIMB_BITS
    val y0 = y and LIMB_MASK
    val low = x0 * y0
    val middle = x1 * y0 + (low ushr LIMB_BITS)
    val cross = (middle and LIMB_MASK) + x0 * y1
    return x1 * y1 + (middle shr LIMB_BITS) + (cross shr LIMB_BITS)
}

/** The order of the exact products [a]·[b] and [c]·[d], compared as 128-bit numbers. */
internal fun compareProducts(a: Long, b: Long, c: Long, d: Long): Int {
    val high = multiplyHigh(a, b).compareTo(multiplyHigh(c, d))
    return if (high != 0) high else (a * b xor Long.MIN_VALUE).compareTo(c * d xor Long.MIN_VALUE)
}
