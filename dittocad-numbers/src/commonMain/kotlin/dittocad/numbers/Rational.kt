package dittocad.numbers

import kotlin.math.abs
import kotlin.math.sign

/**
 * An exact rational number in lowest terms, with a positive denominator. While numerator and denominator fit in 64-bit
 * integers they are held as such and every operation runs on them; one that overflows continues in [BigInt], and a
 * result that fits again returns to 64 bits, so equal values always have the same form.
 */
class Rational private constructor(internal val num: Long, internal val den: Long, internal val big: BigFraction?) : Comparable<Rational> {
    /** Numerator and denominator too large for 64 bits, in lowest terms with a positive denominator. */
    internal class BigFraction(val numerator: BigInt, val denominator: BigInt)

    val numerator: BigInt get() = big?.numerator ?: BigInt.of(num)

    val denominator: BigInt get() = big?.denominator ?: BigInt.of(den)

    val signum: Int get() = big?.numerator?.signum ?: num.sign

    val isInteger: Boolean get() = big?.let { it.denominator == BigInt.ONE } ?: (den == 1L)

    operator fun plus(other: Rational): Rational =
        (if (big == null && other.big == null) addSmall(num, den, other.num, other.den) else null) ?: addBig(this, other)

    operator fun minus(other: Rational): Rational = this + -other

    operator fun unaryMinus(): Rational =
        big?.let { Rational(0, 1, BigFraction(-it.numerator, it.denominator)) } ?: Rational(-num, den, null)

    operator fun times(other: Rational): Rational =
        (if (big == null && other.big == null) multiplySmall(num, den, other.num, other.den) else null) ?: multiplyBig(this, other)

    operator fun div(other: Rational): Rational = this * other.reciprocal()

    fun reciprocal(): Rational {
        if (signum == 0) throw ArithmeticException("division by zero")
        val sign = if (signum < 0) -1 else 1
        return big?.let { normalized(if (sign < 0) -it.denominator else it.denominator, it.numerator.abs()) }
            ?: Rational(sign * den, abs(num), null)
    }

    fun abs(): Rational = if (signum < 0) -this else this

    /** This value raised to [exponent]; a negative exponent raises the reciprocal. */
    fun pow(exponent: Int): Rational = when {
        exponent < 0 -> reciprocal().pow(-exponent)
        else -> normalized(numerator.pow(exponent), denominator.pow(exponent))
    }

    /** The nearest [Double], ties to even; infinite beyond the largest finite double. */
    fun toDouble(): Double = if (big == null && abs(num) <= EXACT_LONG && den <= EXACT_LONG) {
        num.toDouble() / den.toDouble()
    } else {
        quotientToDouble(numerator, denominator)
    }

    override fun compareTo(other: Rational): Int = when {
        big == null && other.big == null && den == other.den -> num.compareTo(other.num)
        big == null && other.big == null -> compareProducts(num, other.den, other.num, den)
        else -> (numerator * other.denominator).compareTo(other.numerator * denominator)
    }

    override fun equals(other: Any?): Boolean = other is Rational && when (val mine = big) {
        null -> other.big == null && num == other.num && den == other.den
        else -> other.big != null && mine.numerator == other.big.numerator && mine.denominator == other.big.denominator
    }

    override fun hashCode(): Int = big?.let { HASH_FACTOR * it.numerator.hashCode() + it.denominator.hashCode() }
        ?: (HASH_FACTOR * num.hashCode() + den.hashCode())

    /** The exact value: the integer, or numerator and denominator separated by a slash. */
    override fun toString(): String = if (isInteger) numerator.toString() else "$numerator/$denominator"

    companion object {
        val ZERO = Rational(0, 1, null)
        val ONE = Rational(1, 1, null)

        fun of(value: Long): Rational = if (value == Long.MIN_VALUE) of(BigInt.of(value), BigInt.ONE) else Rational(value, 1, null)

        fun of(numerator: Long, denominator: Long): Rational =
            reduced(numerator, denominator) ?: of(BigInt.of(numerator), BigInt.of(denominator))

        fun of(numerator: BigInt, denominator: BigInt): Rational {
            if (denominator.isZero) throw ArithmeticException("division by zero")
            val divisor = numerator.gcd(denominator).let { if (denominator.signum < 0) -it else it }
            return normalized(numerator / divisor, denominator / divisor)
        }

        /** The exact value of [value], a dyadic fraction like every finite double. */
        fun of(value: Double): Rational = exactly(value)

        /**
         * The number written in [text] as a decimal, exactly: an optional sign, digits with an optional point, and an
         * optional exponent of ten, as `-12.5`, `0.1` or `2.5e-3`. Null when the text is not such a number.
         */
        fun parseOrNull(text: String): Rational? = parseDecimal(text)

        /** [numerator] over [denominator], in lowest terms, when both fit in the 64-bit form; null otherwise. */
        internal fun reduced(numerator: Long, denominator: Long): Rational? {
            if (denominator == 0L) throw ArithmeticException("division by zero")
            if (numerator == Long.MIN_VALUE || denominator == Long.MIN_VALUE) return null
            val divisor = gcd(abs(numerator), abs(denominator)).let { if (denominator < 0) -it else it }
            return Rational(numerator / divisor, denominator / divisor, null)
        }

        /** A value already in lowest terms, with a positive denominator; zero takes the denominator one. */
        internal fun lowest(numerator: Long, denominator: Long): Rational? = when (numerator) {
            0L -> ZERO
            Long.MIN_VALUE -> null
            else -> Rational(numerator, denominator, null)
        }

        /** As [lowest], for values of any size: held in 64 bits when they fit. */
        internal fun normalized(numerator: BigInt, denominator: BigInt): Rational {
            if (numerator.isZero) return ZERO
            val small = numerator.toLongOrNull()?.takeIf { it != Long.MIN_VALUE }
            val smallDenominator = denominator.toLongOrNull()?.takeIf { it != Long.MIN_VALUE }
            return if (small != null && smallDenominator != null) {
                Rational(small, smallDenominator, null)
            } else {
                Rational(0, 1, BigFraction(numerator, denominator))
            }
        }
    }
}

private const val HASH_FACTOR = 31

/** The largest magnitude up to which every integer is exactly a double: 2^53. */
private const val EXACT_LONG = 1L shl EXACT_DOUBLE_BITS
