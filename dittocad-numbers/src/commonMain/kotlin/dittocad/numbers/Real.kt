package dittocad.numbers

/**
 * An exact real number. A rational combination of the numbers π^k·√r (k any integer, r a square-free positive integer)
 * is kept symbolic: those numbers are linearly independent over the rationals, since π is transcendental and the square
 * roots of distinct square-free integers are independent, so such a value is zero exactly when every coefficient is, and
 * its equality with another is always decided. Anything else is held as a constructive real, an expression evaluated to
 * any precision asked with a guaranteed error bound; it is compared by evaluating until the order shows, and where the
 * precision limit comes first that is reported, never guessed. Equal values may have different forms, so [equals] is
 * identity: [compare] decides equality.
 */
class Real private constructor(internal val terms: Terms?, computed: Constructive?) {
    internal val node: Constructive by lazy(LazyThreadSafetyMode.PUBLICATION) { computed ?: nodeOf(terms.orEmpty()) }

    /** The value, when it is a rational in symbolic form. */
    val rational: Rational?
        get() = terms?.let { if (it.isEmpty()) Rational.ZERO else it[Radical.ONE]?.takeIf { _ -> it.size == 1 } }

    operator fun plus(other: Real): Real {
        val (a, b) = terms to other.terms
        return if (a != null && b != null) Real(sumOf(a, b), null) else Real(null, SumNode(node, other.node))
    }

    operator fun minus(other: Real): Real = this + -other

    operator fun unaryMinus(): Real =
        terms?.let { symbolic -> Real(symbolic.mapValues { -it.value }, null) } ?: Real(null, NegationNode(node))

    operator fun times(other: Real): Real {
        val (a, b) = terms to other.terms
        val product = if (a != null && b != null) productOf(a, b) else null
        return if (product != null) Real(product, null) else Real(null, ProductNode(node, other.node))
    }

    /** This value divided by [other], which must be told apart from zero within the default limit. */
    operator fun div(other: Real): Real {
        val (a, b) = terms to other.terms
        if (b != null && b.isEmpty()) throw ArithmeticException("division by zero")
        val single = b?.entries?.singleOrNull()
        val quotient = if (a != null && single != null) productOf(a, inverseOf(single.key, single.value)) else null
        if (quotient != null) return Real(quotient, null)
        val lower = other.node.lowerExponent(DEFAULT_LIMIT) ?: throw ArithmeticException("the divisor cannot be told apart from zero")
        return Real(null, ProductNode(node, ReciprocalNode(other.node, lower)))
    }

    /** The square root, symbolic where the value is a rational times an even power of π. */
    fun sqrt(): Real {
        val symbolic = terms
        val single = symbolic?.entries?.singleOrNull()
        if (symbolic != null && symbolic.isEmpty()) return ZERO
        if ((single?.value?.signum ?: signum()) == -1) throw ArithmeticException("the square root of a negative number")
        val root = single?.takeIf { it.key.radicand == 1L && it.key.piPower % 2 == 0 }?.let { (radical, coefficient) ->
            squareFreeSplit(coefficient.numerator * coefficient.denominator)?.let { split ->
                Real(mapOf(Radical(radical.piPower / 2, split.free) to Rational.of(split.square, coefficient.denominator)), null)
            }
        }
        return root ?: Real(null, SquareRootNode(node))
    }

    /** This value raised to [exponent]; a negative exponent divides one by the positive power. */
    fun pow(exponent: Int): Real = when {
        exponent < 0 -> ONE / pow(-exponent)
        else -> (1..exponent).fold(ONE) { power, _ -> power * this }
    }

    /** The sign: -1, 0 or 1, or null when the value lies within 2^[limit] of zero and its sign cannot be told. */
    fun signum(limit: Int = DEFAULT_LIMIT): Int? {
        val symbolic = terms
        return when {
            symbolic == null -> node.signum(limit)
            symbolic.isEmpty() -> 0
            symbolic.size == 1 -> symbolic.values.single().signum
            else -> node.signum(limit)
        }
    }

    /** The order of this value and [other], or that they agree to within 2^[limit] and could not be told apart. */
    fun compare(other: Real, limit: Int = DEFAULT_LIMIT): Order = when ((this - other).signum(limit)) {
        null -> Order.Undecided(limit)
        -1 -> Order.Less
        0 -> Order.Equal
        else -> Order.Greater
    }

    /** The nearest double, ties to even, refining until the rounding is certain or the precision reaches 2^[limit]. */
    fun toDouble(limit: Int = DEFAULT_LIMIT): Double {
        rational?.let { return it.toDouble() }
        val start = (node.lowerExponent(limit) ?: return 0.0) - EXACT_DOUBLE_BITS
        var guard = DOUBLE_GUARD
        while (true) {
            val precision = maxOf(limit, start - guard)
            val approximation = node.approximate(precision)
            val (low, high) = listOf(approximation - BigInt.ONE, approximation + BigInt.ONE).map { scaled(it, precision).toDouble() }
            if (low == high || precision <= limit) return scaled(approximation, precision).toDouble()
            guard *= 2
        }
    }

    /** The exact value written out, as `1/2·π + √3`; evaluated values show the expression they evaluate. */
    override fun toString(): String = terms?.let(::textOf) ?: node.toString()

    companion object {
        /** How finely comparisons evaluate unless asked otherwise: to 2^-3000, about 900 decimal places. */
        const val DEFAULT_LIMIT = -3000

        val ZERO = Real(emptyMap(), null)
        val ONE = of(Rational.ONE)
        val PI = Real(mapOf(Radical(1, 1) to Rational.ONE), null)

        fun of(value: Rational): Real = Real(if (value.signum == 0) emptyMap() else mapOf(Radical.ONE to value), null)

        fun of(value: Long): Real = of(Rational.of(value))

        /** The exact value of [value]. */
        fun of(value: Double): Real = of(Rational.of(value))

        /** The value [node] approximates, held as that constructive real. */
        internal fun computed(node: Constructive): Real = Real(null, node)
    }
}

/** The outcome of comparing two reals. */
sealed interface Order {
    data object Less : Order

    data object Equal : Order

    data object Greater : Order

    /** The two agree to within 2^[limit]; whether they are equal is not known. */
    data class Undecided(val limit: Int) : Order
}

/** [value]·2^[exponent] exactly. */
internal fun scaled(value: BigInt, exponent: Int): Rational =
    if (exponent >= 0) Rational.normalized(value shl exponent, BigInt.ONE) else Rational.of(value, BigInt.ONE shl -exponent)

/** Bits beyond a double's significand the first approximation for [Real.toDouble] carries. */
private const val DOUBLE_GUARD = 16
