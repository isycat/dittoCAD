package dittocad.numbers

/**
 * A real number given by how to approximate it: [approximate] at precision p returns an integer a with |a·2^p − x| < 2^p,
 * for any p. These are Boehm's constructive reals, which Android's calculator rests on; each operation below is proved
 * to keep the bound. A node keeps its finest approximation so far, so asking again, or more coarsely, costs nothing.
 */
internal abstract class Constructive {
    /** One approximation: the value at a precision. Published whole, so a reader on another thread sees both or neither. */
    private class Approximation(val precision: Int, val value: BigInt)

    private var finest: Approximation? = null

    fun approximate(precision: Int): BigInt {
        val known = finest
        if (known != null && known.precision <= precision) return known.value.roundShr(precision - known.precision)
        return compute(precision).also { finest = Approximation(precision, it) }
    }

    /** An approximation at [precision] that keeps the bound; called once per precision finer than any before. */
    protected abstract fun compute(precision: Int): BigInt

    /** An exponent m with 2^m below the magnitude, found by approximating ever more finely; null if it is below 2^[limit]. */
    fun lowerExponent(limit: Int): Int? {
        var precision = FIRST_PRECISION
        while (true) {
            val magnitude = approximate(precision).abs()
            if (magnitude >= TWO) return precision + (magnitude - BigInt.ONE).bitLength - 1
            if (precision <= limit) return null
            precision = maxOf(limit, precision * 2)
        }
    }

    /** The sign of the value, or null when it lies within 2^[limit] of zero and so cannot be told. */
    fun signum(limit: Int): Int? {
        var precision = FIRST_PRECISION
        while (true) {
            val approximation = approximate(precision)
            if (!approximation.isZero) return approximation.signum
            if (precision <= limit) return null
            precision = maxOf(limit, precision * 2)
        }
    }
}

/** An exact rational, rounded to each precision asked. */
internal class ExactNode(private val value: Rational) : Constructive() {
    override fun compute(precision: Int): BigInt = roundedQuotient(
        if (precision <= 0) value.numerator shl -precision else value.numerator,
        if (precision <= 0) value.denominator else value.denominator shl precision,
    )

    override fun toString() = value.toString()
}

/** Both approximations two bits finer than asked: their errors add to half a unit, and rounding adds at most half. */
internal class SumNode(private val a: Constructive, private val b: Constructive) : Constructive() {
    override fun compute(precision: Int): BigInt = (a.approximate(precision - 2) + b.approximate(precision - 2)).roundShr(2)

    override fun toString() = "($a + $b)"
}

internal class NegationNode(private val a: Constructive) : Constructive() {
    override fun compute(precision: Int): BigInt = -a.approximate(precision)

    override fun toString() = "-$a"
}

/**
 * With X and Y the factors' approximations, |XY − xy| ≤ |X|·e(y) + |y|·e(x). Bounds on |x| and |y| from approximations
 * at half the precision choose each factor's precision so that both terms stay below a quarter unit.
 */
internal class ProductNode(private val a: Constructive, private val b: Constructive) : Constructive() {
    override fun compute(precision: Int): BigInt {
        val half = precision.floorDiv(2) - 2
        val roughA = a.approximate(half).abs()
        val roughB = b.approximate(half).abs()
        // Both below 2^(half + 1): the product is below 2^(precision - 2), and zero is within the bound.
        if (roughA <= BigInt.ONE && roughB <= BigInt.ONE) return BigInt.ZERO
        val boundA = half + (roughA + BigInt.ONE).bitLength
        val boundB = half + (roughB + BigInt.ONE).bitLength
        val precisionA = precision - boundB - 2
        val precisionB = precision - maxOf(boundA, precisionA) - 3
        return (a.approximate(precisionA) * b.approximate(precisionB)).roundShr(precision - precisionA - precisionB)
    }

    override fun toString() = "$a·$b"
}

/**
 * 1/x for an x known to exceed 2^[lower] in magnitude. With x approximated within 2^q for q = p + 2·lower − 2, the
 * reciprocal of the approximation is within half a unit of 1/x, and the rounded division adds at most half.
 */
internal class ReciprocalNode(private val a: Constructive, private val lower: Int) : Constructive() {
    override fun compute(precision: Int): BigInt {
        if (precision >= -lower) return BigInt.ZERO
        val q = precision + 2 * lower - 2
        val divisor = a.approximate(q)
        val quotient = roundedQuotient(BigInt.ONE shl (-precision - q), divisor.abs())
        return if (divisor.signum < 0) -quotient else quotient
    }

    override fun toString() = "1/$a"
}

/**
 * √max(x, 0). With N the approximation of x at precision 2p − 4, ⌊√N⌋ is within 2 units of √x at precision p − 2, and
 * rounding away those two bits keeps the result within one unit at p.
 */
internal class SquareRootNode(private val a: Constructive) : Constructive() {
    override fun compute(precision: Int): BigInt {
        val radicand = a.approximate(2 * precision - 4)
        return if (radicand.signum <= 0) BigInt.ZERO else radicand.isqrt().roundShr(2)
    }

    override fun toString() = "√$a"
}

/** [numerator] / [denominator], with a positive denominator, rounded to the nearest integer, halves upward. */
internal fun roundedQuotient(numerator: BigInt, denominator: BigInt): BigInt {
    val (quotient, remainder) = ((numerator shl 1) + denominator).divRem(denominator shl 1)
    return if (remainder.signum < 0) quotient - BigInt.ONE else quotient
}

private val TWO = BigInt.of(2)

/** The precision every search for a sign or a size starts at, before it halves the unit again and again. */
private const val FIRST_PRECISION = -16
