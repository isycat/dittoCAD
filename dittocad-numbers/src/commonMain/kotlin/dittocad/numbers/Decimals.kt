package dittocad.numbers

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ulp

/*
 * Every number shown is rounded once, from its exact value, halves away from zero: from a double's exact binary value,
 * a rational's exact value, or a real's certified enclosure. Nothing is ever written in exponent notation.
 */

/** [value] / [unit], written to [precision]. A double filter decides almost every case; the rest are decided exactly. */
internal fun decimalOf(value: Double, unit: Rational, precision: Precision): String {
    require(value.isFinite()) { "an infinite or undefined double has no decimal" }
    return (if (unit == Rational.ONE) filteredDecimal(value, precision) else null) ?: decimalOf(Rational.of(value) / unit, precision)
}

internal fun decimalOf(value: Rational, precision: Precision): String {
    if (value.signum == 0) return "0"
    val places = precision.placesFor(decimalExponent(value.abs()))
    return written(roundedScaled(value, places), places)
}

/**
 * A real, rounded from approximations ever finer until both ends of the enclosure round alike. A value on a rounding
 * boundary never settles, so after [LAST_GUARD] bits it is written to one place more, where the boundary is the middle of
 * a step and settles at once: the digits shown are then still correctly rounded, one more of them.
 */
internal fun decimalOf(value: Real, precision: Precision): String {
    value.rational?.let { return decimalOf(it, precision) }
    val node = value.node
    val lower = node.lowerExponent(Real.DEFAULT_LIMIT) ?: return "0"
    val estimate = node.approximate(lower - MAGNITUDE_GUARD).abs() - BigInt.ONE
    val places = precision.placesFor(decimalExponent(scaled(estimate, lower - MAGNITUDE_GUARD)))
    return certifiedDecimal(node, places) ?: checkNotNull(certifiedDecimal(node, places + 1)) { "a real rounded at two boundaries" }
}

/**
 * The double case: [value] times 10^places in double arithmetic is within one unit in the last place of the exact
 * product, so when that product is more than a unit away from the half-integers either side, its rounding is certain.
 */
private fun filteredDecimal(value: Double, precision: Precision): String? {
    val magnitude = abs(value)
    if (magnitude == 0.0) return "0"
    val places = precision.decimals
    val smallest = precision.significant - 1 - places
    // At or above 10^smallest the precision's own decimals apply; nearer than the margin, the exact way decides.
    val plain = places <= MAX_EXACT_POWER && abs(smallest) <= MAX_EXACT_POWER && magnitude > tenTo(smallest) * NEAR_ONE
    val scaled = magnitude * tenTo(minOf(places, MAX_EXACT_POWER))
    val nearest = floor(scaled + HALF)
    val certain = scaled < FILTER_LIMIT && scaled - (nearest - HALF) > scaled.ulp && nearest + HALF - scaled > scaled.ulp
    return if (plain && certain) written(value < 0 && nearest > 0, nearest.toLong().toString(), places) else null
}

private fun certifiedDecimal(node: Constructive, places: Int): String? {
    val decimalBits = (places * LOG2_TEN_UPPER + LOG2_TEN_SCALE - 1) / LOG2_TEN_SCALE
    return generateSequence(FIRST_GUARD) { it * 2 }.takeWhile { it <= LAST_GUARD }.firstNotNullOfOrNull { guard ->
        val precision = -(decimalBits + guard)
        val approximation = node.approximate(precision)
        val low = roundedScaled(scaled(approximation - BigInt.ONE, precision), places)
        val high = roundedScaled(scaled(approximation + BigInt.ONE, precision), places)
        if (low == high) written(low, places) else null
    }
}

/** [value]·10^[places] rounded to an integer, halves away from zero. */
private fun roundedScaled(value: Rational, places: Int): BigInt {
    val (quotient, remainder) = (value.numerator.abs() * BigInt.TEN.pow(places)).divRem(value.denominator)
    val magnitude = if (remainder shl 1 >= value.denominator) quotient + BigInt.ONE else quotient
    return if (value.signum < 0) -magnitude else magnitude
}

/** The exponent e with 10^e ≤ [value] < 10^(e + 1), for a positive value: estimated from bit lengths, then settled. */
internal fun decimalExponent(value: Rational): Int {
    var exponent = floor((value.numerator.bitLength - value.denominator.bitLength) * LOG10_TWO).toInt()
    while (tenToThe(exponent + 1) <= value) exponent++
    while (tenToThe(exponent) > value) exponent--
    return exponent
}

private fun tenToThe(exponent: Int): Rational =
    if (exponent >= 0) Rational.of(BigInt.TEN.pow(exponent), BigInt.ONE) else Rational.of(BigInt.ONE, BigInt.TEN.pow(-exponent))

private fun written(scaled: BigInt, places: Int): String = written(scaled.signum < 0, scaled.abs().toString(), places)

/** The integer [digits] with its last [places] digits after the point, trailing zeros dropped; no sign on zero. */
private fun written(negative: Boolean, digits: String, places: Int): String {
    val padded = digits.padStart(places + 1, '0')
    val whole = padded.substring(0, padded.length - places)
    val fraction = padded.substring(padded.length - places).trimEnd('0')
    val sign = if (negative && (fraction.isNotEmpty() || whole.any { it != '0' })) "-" else ""
    return sign + whole + if (fraction.isEmpty()) "" else ".$fraction"
}

/** 10^[exponent] as a double: exact for exponents up to 22, and within half a unit in the last place below zero. */
private fun tenTo(exponent: Int): Double = if (exponent >= 0) DOUBLE_POWERS[exponent] else 1.0 / DOUBLE_POWERS[-exponent]

/** Powers of ten that doubles hold exactly. */
private const val MAX_EXACT_POWER = 22
private val DOUBLE_POWERS = DoubleArray(MAX_EXACT_POWER + 1).also { powers ->
    powers[0] = 1.0
    for (i in 1..MAX_EXACT_POWER) powers[i] = powers[i - 1] * DECIMAL_BASE
}

private const val DECIMAL_BASE = 10.0
private const val HALF = 0.5

/** Below 2^51 a double's unit in the last place is at most a quarter, so adding a half and flooring are exact. */
private val FILTER_LIMIT = (1L shl FILTER_BITS).toDouble()
private const val FILTER_BITS = 51

/** A margin above one, far wider than the error of [tenTo], so a value this near a power of ten goes the exact way. */
private const val NEAR_ONE = 1.0 + 1.0 / (1L shl 40)

/** log₁₀ 2, for estimates that are settled exactly afterwards. */
private const val LOG10_TWO = 0.30102999566398120

/** log₂ 10 rounded up, as 3.3220, so that places·3.3220 bits always cover places decimal digits. */
private const val LOG2_TEN_UPPER = 33_220
private const val LOG2_TEN_SCALE = 10_000

/** Bits beyond a real's leading bit used to find its decimal magnitude. */
private const val MAGNITUDE_GUARD = 8

private const val FIRST_GUARD = 8
private const val LAST_GUARD = 512
