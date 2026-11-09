package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.numbers.BigInt
import dittocad.numbers.Notation
import dittocad.numbers.Order
import dittocad.numbers.Rational
import dittocad.numbers.Real
import dittocad.numbers.acos
import dittocad.numbers.asin
import dittocad.numbers.atan
import dittocad.numbers.atan2
import dittocad.numbers.cos
import dittocad.numbers.sin
import dittocad.numbers.tan

/**
 * A value known exactly, in the model's units, millimetres and radians, with its dimension: what an expression is
 * before it is cached as a double. Equal values may have different forms; [Real.compare] decides equality.
 */
class ExactQuantity(val value: Real, val dimension: Dimension) {
    /** The value as the double evaluation caches. */
    val quantity: Quantity get() = Quantity(value.toDouble(), dimension)

    /** The value as [notation] writes it, correctly rounded from the exact value. */
    fun written(notation: Notation): String = when (dimension) {
        Dimension.LENGTH -> notation.length(value)
        Dimension.AREA -> notation.area(value)
        Dimension.VOLUME -> notation.volume(value)
        Dimension.ANGLE -> notation.angle(value)
        Dimension.NONE -> notation.number(value)
        else -> "${notation.number(value)} ($dimension)"
    }

    override fun toString(): String = written(Notation.TYPED)
}

/**
 * The expression's exact value, with the exact values of the names it reads from [values]. Null where some part of it
 * has no exact value here: a name with none, a function computed only in binary (`exp`, `ln`, the hyperbolic ones, a
 * cube root), a comparison or a sign the default limit cannot settle, or anything the double evaluation reports as a
 * problem (a division by zero, mixed dimensions). Literals are their decimal text, units their exact sizes, + − × ÷
 * stay rational, and roots, π and trigonometry stay exact reals.
 */
fun Expression.exactly(values: (String) -> ExactQuantity?): ExactQuantity? = try {
    exactValueOf(this, values)
} catch (_: ArithmeticException) {
    null
}

private fun exactValueOf(expression: Expression, values: (String) -> ExactQuantity?): ExactQuantity? = when (expression) {
    is Expression.Literal -> Rational.parseOrNull(expression.number.text)?.let { number ->
        val unit = expression.unit
        ExactQuantity(Real.of(number) * (unit?.exact ?: Real.ONE), unit?.dimension ?: Dimension.NONE)
    }
    is Expression.Name -> values(expression.name)
    is Expression.Negation -> exactValueOf(expression.operand, values)?.let { ExactQuantity(-it.value, it.dimension) }
    is Expression.Binary -> {
        val left = exactValueOf(expression.left, values)
        val right = exactValueOf(expression.right, values)
        if (left == null || right == null) null else exactArithmetic(expression.operator, left, right)
    }
    is Expression.Call -> expression.arguments.map {
        exactValueOf(it, values) ?: return null
    }.let { exactFunction(expression.function, it) }
}

private fun exactArithmetic(operator: Operator, left: ExactQuantity, right: ExactQuantity): ExactQuantity? = when (operator) {
    Operator.PLUS -> if (left.dimension == right.dimension) ExactQuantity(left.value + right.value, left.dimension) else null
    Operator.MINUS -> if (left.dimension == right.dimension) ExactQuantity(left.value - right.value, left.dimension) else null
    Operator.TIMES -> ExactQuantity(left.value * right.value, left.dimension + right.dimension)
    Operator.DIVIDE -> ExactQuantity(left.value / right.value, left.dimension - right.dimension)
}

/** [function] at exact [arguments], or null where it has no exact value here. */
private fun exactFunction(function: MathFunction, arguments: List<ExactQuantity>): ExactQuantity? = when (function) {
    MathFunction.PI -> ExactQuantity(Real.PI, Dimension.NONE)
    MathFunction.SQRT -> root(arguments.single())
    MathFunction.ABS, MathFunction.SIGN -> signed(function, arguments.single())
    in TRIGONOMETRY -> trigonometric(function, arguments.single())
    in OF_TWO_ALIKE -> ofTwoAlike(function, arguments[0], arguments[1])
    MathFunction.POW -> plainOf(arguments[1])?.rational?.let { exponent -> power(arguments[0], exponent) }
    in ROUNDINGS -> plainOf(arguments.single())?.rational?.let {
        ExactQuantity(Real.of(Rational.of(whole(function, it), BigInt.ONE)), Dimension.NONE)
    }
    // Computed only in binary: cube roots, the hyperbolic functions, exp, the logarithms and e have no exact value here.
    else -> null
}

/** The square root, of a quantity whose dimension it halves: the side of an area is a length. */
private fun root(of: ExactQuantity): ExactQuantity? = of.takeIf { it.dimension.length % 2 == 0 && it.dimension.angle % 2 == 0 }?.let {
    ExactQuantity(it.value.sqrt(), Dimension(it.dimension.length / 2, it.dimension.angle / 2))
}

private fun signed(function: MathFunction, of: ExactQuantity): ExactQuantity {
    val sign = signOf(of.value)
    return if (function == MathFunction.SIGN) {
        ExactQuantity(Real.of(sign.toLong()), Dimension.NONE)
    } else {
        ExactQuantity(if (sign < 0) -of.value else of.value, of.dimension)
    }
}

/** Trigonometry of an angle, or of a plain number as radians; the inverses of plain numbers, giving angles. */
private fun trigonometric(function: MathFunction, of: ExactQuantity): ExactQuantity? {
    val turned = of.value.takeIf { of.dimension == Dimension.ANGLE || of.dimension == Dimension.NONE }
    val plain = plainOf(of)
    return when (function) {
        MathFunction.SIN -> turned?.sin()?.let { ExactQuantity(it, Dimension.NONE) }
        MathFunction.COS -> turned?.cos()?.let { ExactQuantity(it, Dimension.NONE) }
        MathFunction.TAN -> turned?.tan()?.let { ExactQuantity(it, Dimension.NONE) }
        MathFunction.ASIN -> plain?.asin()?.let { ExactQuantity(it, Dimension.ANGLE) }
        MathFunction.ACOS -> plain?.acos()?.let { ExactQuantity(it, Dimension.ANGLE) }
        else -> plain?.atan()?.let { ExactQuantity(it, Dimension.ANGLE) }
    }
}

/** A function of two quantities of one dimension: the angle of a direction, the smaller or larger, the hypotenuse. */
private fun ofTwoAlike(function: MathFunction, a: ExactQuantity, b: ExactQuantity): ExactQuantity? = when {
    a.dimension != b.dimension -> null
    function == MathFunction.ATAN2 -> ExactQuantity(atan2(a.value, b.value), Dimension.ANGLE)
    function == MathFunction.HYPOT -> ExactQuantity((a.value * a.value + b.value * b.value).sqrt(), a.dimension)
    else -> chosen(function, a, b)
}

private fun plainOf(of: ExactQuantity): Real? = of.value.takeIf { of.dimension == Dimension.NONE }

private val TRIGONOMETRY =
    setOf(MathFunction.SIN, MathFunction.COS, MathFunction.TAN, MathFunction.ASIN, MathFunction.ACOS, MathFunction.ATAN)
private val OF_TWO_ALIKE = setOf(MathFunction.ATAN2, MathFunction.MIN, MathFunction.MAX, MathFunction.HYPOT)
private val ROUNDINGS = setOf(MathFunction.FLOOR, MathFunction.CEIL, MathFunction.ROUND, MathFunction.TRUNCATE)

/** The sign of [value], where the default limit settles it; a value that cannot be told from zero has none here. */
private fun signOf(value: Real): Int = value.signum() ?: throw ArithmeticException("the sign cannot be settled")

private fun chosen(function: MathFunction, a: ExactQuantity, b: ExactQuantity): ExactQuantity? {
    val order = a.value.compare(b.value)
    if (order is Order.Undecided) return null
    val firstWins = if (function == MathFunction.MIN) order != Order.Greater else order != Order.Less
    return if (firstWins) a else b
}

/** [base] to a whole [exponent]; a plain number's other powers are computed only in binary. */
private fun power(base: ExactQuantity, exponent: Rational): ExactQuantity? {
    if (exponent.denominator != BigInt.ONE) return null
    val whole = exponent.toDouble().takeIf { kotlin.math.abs(it) <= MAX_POWER }?.toInt() ?: return null
    val dimension = Dimension(base.dimension.length * whole, base.dimension.angle * whole)
    return ExactQuantity(base.value.pow(whole), dimension)
}

/** The whole number [function] makes of [value]: rounded down, up, to the nearest with halves to even, or toward zero. */
private fun whole(function: MathFunction, value: Rational): BigInt {
    val (quotient, remainder) = value.numerator.divRem(value.denominator)
    val floor = if (remainder.signum < 0) quotient - BigInt.ONE else quotient
    val exact = remainder.isZero
    return when (function) {
        MathFunction.FLOOR -> floor
        MathFunction.CEIL -> if (exact) floor else floor + BigInt.ONE
        MathFunction.TRUNCATE -> quotient
        else -> {
            // Kotlin's round: to the nearest, a half to the even neighbour. What lies above the floor, over the denominator:
            val above = if (remainder.signum < 0) remainder + value.denominator else remainder
            val half = (above + above).compareTo(value.denominator)
            when {
                exact || half < 0 -> floor
                half > 0 -> floor + BigInt.ONE
                else -> if ((floor % BigInt.of(2L)).isZero) floor else floor + BigInt.ONE
            }
        }
    }
}

/** Powers past this are left to the double evaluation: an exact value that large helps nobody. */
private const val MAX_POWER = 1024.0
