package dittocad.numbers

/**
 * The sine: exact where this value is a whole number of twelfths of π, (√6 − √2)/4 at π/12; otherwise a constructive
 * real, the series after the value is brought within a quarter turn of zero, to any precision with a guaranteed bound.
 */
fun Real.sin(): Real = sineOf(this, QUARTER_TURN_NONE)

/** The cosine, the sine a quarter turn on: exact at whole twelfths of π, as [sin] is. */
fun Real.cos(): Real = sineOf(this, QUARTER_TURN_ONE)

/** The tangent: exact at whole twelfths of π, 2 − √3 at π/12, and none at a quarter turn; elsewhere the sine over the cosine. */
fun Real.tan(): Real {
    val twelfths = piTwelfths(this) ?: return sin() / cos()
    // The tangent turns every half turn: the same at n and at n − 12, so n is taken from −6 to 5.
    val n = (twelfths + TWELFTHS_PER_QUARTER).mod(TWELFTHS_PER_HALF_TURN) - TWELFTHS_PER_QUARTER
    if (n == -TWELFTHS_PER_QUARTER) throw ArithmeticException("the tangent of a quarter turn")
    return tangentTable[kotlin.math.abs(n)].let { if (n < 0) -it else it }
}

/**
 * The arctangent, in (−π/2, π/2): exact where this value is the tangent of a whole number of twelfths of π (1 gives
 * π/4, 2 − √3 gives π/12). Otherwise a value beyond ±1.4 is turned into one within ±0.72 by atan x = ±π/2 − atan(1/x),
 * and three halvings, atan x = 2·atan(x / (1 + √(1 + x²))), bring it within ±0.13, where the series converges quickly.
 */
fun Real.atan(): Real {
    terms?.let { symbolic -> arctangentTable.firstOrNull { (tangent, _) -> tangent.terms == symbolic }?.let { return it.second } }
    val rough = node.approximate(ROUGH_PRECISION)
    if (rough.abs() > FAR_FROM_ZERO) {
        val side = Real.of(rough.signum.toLong())
        return HALF_PI * side - (Real.ONE / this).atan()
    }
    var halved = this
    repeat(HALVINGS) { halved = halved / (Real.ONE + (Real.ONE + halved * halved).sqrt()) }
    return Real.computed(ArctangentSeriesNode(halved.node)) * Real.of(1L shl HALVINGS)
}

/** The arcsine, in [−π/2, π/2], of a value within ±1: exact at the sines of whole twelfths of π. */
fun Real.asin(): Real {
    terms?.let { symbolic ->
        arcsineTwelfths.firstOrNull { sineTable[it.mod(TWELFTHS_PER_TURN)].terms == symbolic }?.let { return twelfthsOfPi(it) }
    }
    val left = (Real.ONE - this * this).signum() ?: throw ArithmeticException("the arcsine of a value that cannot be told from ±1")
    if (left < 0) throw ArithmeticException("the arcsine of a value beyond ±1")
    return if (left == 0) HALF_PI * Real.of(signum()?.toLong() ?: 0L) else (this / (Real.ONE - this * this).sqrt()).atan()
}

/** The arccosine, in [0, π], of a value within ±1: π/2 less the arcsine. */
fun Real.acos(): Real = HALF_PI - asin()

/**
 * The angle of the point ([x], [y]) from the x axis, in (−π, π], as Kotlin's `atan2` gives it: zero at the origin. The
 * signs of [x] and [y] must be told apart from zero within the default limit.
 */
fun atan2(y: Real, x: Real): Real {
    val (ySign, xSign) = listOf(y, x).map { it.signum() ?: throw ArithmeticException("a coordinate that cannot be told from zero") }
    return when {
        xSign > 0 -> (y / x).atan()
        xSign < 0 -> (y / x).atan() + if (ySign >= 0) Real.PI else -Real.PI
        else -> HALF_PI * Real.of(ySign.toLong())
    }
}

/** The sine of [x] turned on by [quarterTurns] quarter turns. */
private fun sineOf(x: Real, quarterTurns: Int): Real {
    piTwelfths(x)?.let { twelfths -> return sineTable[(twelfths + quarterTurns * TWELFTHS_PER_QUARTER).mod(TWELFTHS_PER_TURN)] }
    // The nearest whole number of quarter turns, within three quarters of one: the rest is within 1.2 of zero.
    val turns = (x / HALF_PI).node.approximate(QUARTER_PRECISION).roundShr(-QUARTER_PRECISION)
    val rest = x - HALF_PI * Real.of(Rational.of(turns, BigInt.ONE))
    val quadrant = (smallInt(turns.rem(BigInt.of(QUARTERS.toLong()))) + quarterTurns).mod(QUARTERS)
    val series = Real.computed(TaylorSineNode(rest.node, cosine = quadrant % 2 == 1))
    return if (quadrant >= 2) -series else series
}

/** The whole number of twelfths of π [x] is, or null where it is not one. */
private fun piTwelfths(x: Real): Int? {
    val symbolic = x.terms ?: return null
    val multiple = when {
        symbolic.isEmpty() -> Rational.ZERO
        symbolic.size == 1 -> symbolic[Radical(1, 1)] ?: return null
        else -> return null
    }
    val twelfths = multiple * Rational.of(TWELFTHS_PER_HALF_TURN.toLong())
    if (twelfths.denominator != BigInt.ONE) return null
    return smallInt(twelfths.numerator.rem(BigInt.of(TWELFTHS_PER_TURN.toLong())))
}

/** [value], a whole number small enough for an Int, as one. */
private fun smallInt(value: BigInt): Int = Rational.of(value, BigInt.ONE).toDouble().toInt()

private fun twelfthsOfPi(twelfths: Int): Real = Real.PI * Real.of(Rational.of(twelfths.toLong(), TWELFTHS_PER_HALF_TURN.toLong()))

private val HALF_PI = Real.PI / Real.of(2L)

/** sin(nπ/12) for n from 0 to 23, each in symbolic form. */
private val sineTable: List<Real> by lazy {
    val (two, three, six) = listOf(2L, 3L, 6L).map { Real.of(it).sqrt() }
    val half = Real.of(Rational.of(1L, 2L))
    val quarter = Real.of(Rational.of(1L, 4L))
    val rising = listOf(Real.ZERO, (six - two) * quarter, half, two * half, three * half, (six + two) * quarter, Real.ONE)
    val halfTurn = rising + rising.reversed().drop(1)
    halfTurn + halfTurn.drop(1).dropLast(1).map { -it }
}

/** The twelfths of π an arcsine can be, from −6 to 6. */
private val arcsineTwelfths: IntRange = -TWELFTHS_PER_QUARTER..TWELFTHS_PER_QUARTER

/** tan(nπ/12) for n from 0 to 5, each in symbolic form. */
private val tangentTable: List<Real> by lazy {
    val three = Real.of(3L).sqrt()
    val two = Real.of(2L)
    listOf(Real.ZERO, two - three, three / Real.of(3L), Real.ONE, three, two + three)
}

/** Each tangent of a whole number of twelfths of π from −5 to 5, with the angle it is the tangent of. */
private val arctangentTable: List<Pair<Real, Real>> by lazy {
    tangentTable.withIndex().flatMap { (n, tangent) ->
        if (n == 0) listOf(tangent to Real.ZERO) else listOf(tangent to twelfthsOfPi(n), -tangent to twelfthsOfPi(-n))
    }
}

/**
 * sin x, or cos x, for |x| ≤ 2, by its Taylor series summed in fixed point. Each term comes from the last times x²
 * over two whole numbers, |x²| over their product at most 2/3, so a term's rounding error stays below 6 units however
 * many terms there are; the series alternates with terms falling, so stopping at a zero term leaves less than a unit;
 * and the input's own unit of error moves the sine at most a unit. With N terms, at most w + 8 at w working bits, the
 * sum is within 6N + 8 units, which the guard bits keep below a quarter of the unit asked for.
 */
internal class TaylorSineNode(private val a: Constructive, private val cosine: Boolean) : Constructive() {
    override fun compute(precision: Int): BigInt {
        val working = workingPrecision(precision)
        val bits = -working
        val x = a.approximate(working)
        val square = (x * x).scaledDown(bits)
        var term = if (cosine) BigInt.ONE shl bits else x
        var sum = term
        var n = if (cosine) 1 else 2
        while (!term.isZero) {
            term = -(term * square).scaledDown(bits).truncatedBy(n.toLong() * (n + 1))
            sum += term
            n += 2
        }
        return sum.roundShr(precision - working)
    }

    override fun toString() = if (cosine) "cos($a)" else "sin($a)"
}

/**
 * atan x for |x| ≤ 1/4 by its series x − x³/3 + x⁵/5 − ..., summed in fixed point: each power is the last times x², at
 * most 1/16 of it, so its rounding error stays below 1.1 units, and a term's below 2.1; the terms alternate and fall,
 * so stopping at a zero power leaves less than a unit, and the input's unit of error moves the arctangent at most a
 * unit. The guard bits keep the whole below a quarter of the unit asked for.
 */
internal class ArctangentSeriesNode(private val a: Constructive) : Constructive() {
    override fun compute(precision: Int): BigInt {
        val working = workingPrecision(precision)
        val bits = -working
        val x = a.approximate(working)
        val square = (x * x).scaledDown(bits)
        var power = x
        var sum = x
        var n = 1
        while (!power.isZero) {
            power = (power * square).scaledDown(bits)
            val term = power.truncatedBy(2L * n + 1)
            sum = if (n % 2 == 1) sum - term else sum + term
            n++
        }
        return sum.roundShr(precision - working)
    }

    override fun toString() = "atan($a)"
}

/**
 * The precision a series is summed at for an answer at [precision]: finer by guard bits that keep 6·(w + 8) + 8 units
 * of error, at w working bits, below a quarter of the unit asked for.
 */
private fun workingPrecision(precision: Int): Int {
    val estimate = maxOf(-precision, 0) + GUARD_ALLOWANCE
    val guard = BigInt.of(ERROR_PER_TERM * (estimate + TERMS_BEYOND) + ERROR_BEYOND).bitLength + 2
    return minOf(precision, 0) - guard
}

/** This value divided by [divisor], positive, rounded toward zero whatever its sign. */
private fun BigInt.truncatedBy(divisor: Long): BigInt = this / BigInt.of(divisor)

/** This value divided by 2^[bits], rounded toward zero, so a series' terms shrink to zero whatever their sign. */
private fun BigInt.scaledDown(bits: Int): BigInt = if (signum < 0) -((-this) shr bits) else this shr bits

private const val QUARTER_TURN_NONE = 0
private const val QUARTER_TURN_ONE = 1
private const val QUARTERS = 4
private const val TWELFTHS_PER_QUARTER = 6
private const val TWELFTHS_PER_HALF_TURN = 12
private const val TWELFTHS_PER_TURN = 24
private const val HALVINGS = 3

/** How finely the number of quarter turns in a value is found: to a quarter of one. */
private const val QUARTER_PRECISION = -2

/** How finely a value is first sized, to a sixteenth, and the size past which atan works from the reciprocal: 1.5. */
private const val ROUGH_PRECISION = -4
private val FAR_FROM_ZERO = BigInt.of(24L)

private const val ERROR_PER_TERM = 6L
private const val TERMS_BEYOND = 8L
private const val ERROR_BEYOND = 8L
private const val GUARD_ALLOWANCE = 64
