package dittocad.numbers

import kotlin.math.abs

/** The exact value of a finite double: its significand times a power of two. */
internal fun exactly(value: Double): Rational {
    require(value.isFinite()) { "an infinite or undefined double has no exact value" }
    if (value == 0.0) return Rational.ZERO
    val bits = value.toRawBits()
    val biased = ((bits ushr MANTISSA_BITS) and EXPONENT_FIELD).toInt()
    val fraction = bits and FRACTION_FIELD
    val significand = if (biased == 0) fraction else fraction or (1L shl MANTISSA_BITS)
    val exponent = (if (biased == 0) MIN_NORMAL_EXPONENT else biased - EXPONENT_BIAS) - MANTISSA_BITS
    val zeros = significand.countTrailingZeroBits()
    val odd = if (bits < 0) -(significand shr zeros) else significand shr zeros
    val power = exponent + zeros
    val oddBits = Long.SIZE_BITS - abs(odd).countLeadingZeroBits()
    return when {
        power >= 0 && oddBits + power < SIGN_BIT -> Rational.of(odd shl power)
        power >= 0 -> Rational.normalized(BigInt.of(odd) shl power, BigInt.ONE)
        -power < SIGN_BIT -> Rational.of(odd, 1L shl -power)
        else -> Rational.normalized(BigInt.of(odd), BigInt.ONE shl -power)
    }
}

/** The double nearest to [numerator] / [denominator], with a positive denominator; ties to even. */
internal fun quotientToDouble(numerator: BigInt, denominator: BigInt): Double {
    val difference = numerator.bitLength - denominator.bitLength
    val magnitude = when {
        numerator.isZero || difference < MIN_SUBNORMAL_EXPONENT - 2 -> 0.0
        difference > MAX_DOUBLE_EXPONENT + 2 -> Double.POSITIVE_INFINITY
        else -> {
            // Scaled so that the quotient has ROUNDING_BITS or one more, and the remainder says whether it is exact.
            val shift = ROUNDING_BITS - difference
            val n = numerator.abs()
            val (quotient, remainder) = if (shift >= 0) (n shl shift).divRem(denominator) else n.divRem(denominator shl -shift)
            nearestDouble(quotient.magnitudeLong(), !remainder.isZero, -shift)
        }
    }
    return if (numerator.signum < 0) -magnitude else magnitude
}

/** The decimal number [text] exactly, or null when it is not one; see [Rational.parseOrNull]. */
internal fun parseDecimal(text: String): Rational? {
    val (sign, whole, fraction, exponent) = DECIMAL.matchEntire(text)?.destructured ?: return null
    if (whole.isEmpty() && fraction.isEmpty()) return null
    val power = (if (exponent.isEmpty()) 0 else exponent.toIntOrNull() ?: return null) - fraction.length
    if (power !in -MAX_DECIMAL_EXPONENT..MAX_DECIMAL_EXPONENT) return null
    val digits = (whole + fraction).trimStart('0')
    if (digits.length <= LONG_DIGITS && abs(power) <= LONG_DIGITS) {
        val mantissa = (sign + digits.ifEmpty { "0" }).toLong()
        val scale = LONG_POWERS_OF_TEN[abs(power)]
        return when {
            power < 0 -> Rational.of(mantissa, scale)
            productFits(mantissa, scale) -> Rational.of(mantissa * scale)
            else -> Rational.of(BigInt.of(mantissa) * BigInt.of(scale), BigInt.ONE)
        }
    }
    val mantissa = BigInt.parseOrNull(sign + digits.ifEmpty { "0" }) ?: return null
    val scale = BigInt.TEN.pow(abs(power))
    return if (power >= 0) Rational.of(mantissa * scale, BigInt.ONE) else Rational.of(mantissa, scale)
}

private val DECIMAL = Regex("""([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?""")

private const val EXPONENT_FIELD = 0x7FFL
private const val FRACTION_FIELD = (1L shl MANTISSA_BITS) - 1

/** Decimal digits that always fit in a [Long]. */
private const val LONG_DIGITS = 18
private const val DECIMAL_BASE = 10L
private val LONG_POWERS_OF_TEN = LongArray(LONG_DIGITS + 1) { power -> (1..power).fold(1L) { product, _ -> product * DECIMAL_BASE } }

/** Powers of ten beyond this are not read: such a value would take more memory than any model holds. */
private const val MAX_DECIMAL_EXPONENT = 10_000
