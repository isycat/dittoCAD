package dittocad.numbers

import kotlin.math.abs

/*
 * Sums and products in lowest terms, after Knuth (The Art of Computer Programming, volume 2, 4.5.1): common factors are
 * taken out before multiplying, so intermediate values stay as small as the result allows. The 64-bit forms return
 * null where a step would overflow, and the caller continues with BigInt. They allocate nothing but their result.
 */

internal fun addSmall(a: Long, b: Long, c: Long, d: Long): Rational? = when {
    b == d -> addOverCommonDenominator(a, c, b)
    d == 1L -> addInteger(a, b, c)
    b == 1L -> addInteger(c, d, a)
    else -> gcd(b, d).let { g -> if (g == 1L) addOverCoprimeDenominators(a, b, c, d) else addOverSharedFactor(a, b, c, d, g) }
}

/** a/b + n = (a + n·b)/b, in lowest terms already: gcd(a + n·b, b) = gcd(a, b) = 1. */
private fun addInteger(a: Long, b: Long, n: Long): Rational? {
    if (!productFits(n, b)) return null
    val scaled = n * b
    val sum = a + scaled
    return if (sumFits(a, scaled, sum)) Rational.lowest(sum, b) else null
}

private fun addOverCommonDenominator(a: Long, c: Long, denominator: Long): Rational? {
    val sum = a + c
    return when {
        !sumFits(a, c, sum) -> null
        denominator == 1L -> Rational.lowest(sum, 1)
        else -> Rational.reduced(sum, denominator)
    }
}

/** With gcd(b, d) = 1 the sum (ad + cb)/bd is already in lowest terms. */
private fun addOverCoprimeDenominators(a: Long, b: Long, c: Long, d: Long): Rational? {
    if (!productFits(a, d) || !productFits(c, b) || !productFits(b, d)) return null
    val ad = a * d
    val cb = c * b
    val sum = ad + cb
    return if (sumFits(ad, cb, sum)) Rational.lowest(sum, b * d) else null
}

/** With g = gcd(b, d) > 1, the sum is t/(b/g · d) for t = a·d/g + c·b/g, and only gcd(t, g) is left to divide out. */
private fun addOverSharedFactor(a: Long, b: Long, c: Long, d: Long, g: Long): Rational? {
    val bg = b / g
    val dg = d / g
    if (!productFits(a, dg) || !productFits(c, bg)) return null
    val left = a * dg
    val right = c * bg
    val sum = left + right
    if (!sumFits(left, right, sum) || sum == Long.MIN_VALUE) return null
    val g2 = gcd(abs(sum), g)
    val dg2 = d / g2
    return if (productFits(bg, dg2)) Rational.lowest(sum / g2, bg * dg2) else null
}

internal fun multiplySmall(a: Long, b: Long, c: Long, d: Long): Rational? {
    if (a == 0L || c == 0L) return Rational.ZERO
    if (b == 1L && d == 1L) return if (productFits(a, c)) Rational.lowest(a * c, 1) else null
    val g1 = gcd(abs(a), d)
    val g2 = gcd(abs(c), b)
    val n1 = a / g1
    val n2 = c / g2
    val d1 = d / g1
    val d2 = b / g2
    return if (productFits(n1, n2) && productFits(d1, d2)) Rational.lowest(n1 * n2, d1 * d2) else null
}

internal fun addBig(x: Rational, y: Rational): Rational {
    val b = x.denominator
    val d = y.denominator
    val g = b.gcd(d)
    if (g == BigInt.ONE) return Rational.normalized(x.numerator * d + y.numerator * b, b * d)
    val bg = b / g
    val sum = x.numerator * (d / g) + y.numerator * bg
    val g2 = sum.gcd(g)
    return Rational.normalized(sum / g2, bg * (d / g2))
}

internal fun multiplyBig(x: Rational, y: Rational): Rational {
    if (x.signum == 0 || y.signum == 0) return Rational.ZERO
    val g1 = x.numerator.gcd(y.denominator)
    val g2 = y.numerator.gcd(x.denominator)
    return Rational.normalized((x.numerator / g1) * (y.numerator / g2), (x.denominator / g2) * (y.denominator / g1))
}
