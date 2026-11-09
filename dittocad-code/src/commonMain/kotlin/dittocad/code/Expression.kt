package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import kotlin.math.pow

/**
 * A value as maths or a script defines it: what a parameter, a dimension or an argument is. Exact: a literal keeps the
 * decimal text it was written as, and evaluating gives the approximation cached beside it.
 */
sealed interface Expression {
    /** A number as written, with its unit; [control] names it where a script's source has it as a control. */
    data class Literal(val number: Decimal, val unit: Unit? = null, val control: ControlId? = null) : Expression

    /** A parameter, by name: the model's, or one the same script declares. */
    data class Name(val name: String) : Expression

    data class Binary(val operator: Operator, val left: Expression, val right: Expression) : Expression

    data class Negation(val operand: Expression) : Expression

    data class Call(val function: MathFunction, val arguments: List<Expression>) : Expression {
        init {
            require(arguments.size == function.arity) { "${function.written} takes ${function.arity} argument(s)" }
        }
    }

    companion object {
        val ZERO_LENGTH = Literal(Decimal.ZERO, Unit.MILLIMETRE)
    }
}

/** Arithmetic between two values; operators of higher [precedence] bind first. */
enum class Operator(val symbol: Char, val precedence: Int, val verb: String) {
    PLUS('+', 1, "add"),
    MINUS('-', 1, "subtract"),
    TIMES('*', 2, "multiply"),
    DIVIDE('/', 2, "divide"),
    ;

    companion object {
        fun of(symbol: Char): Operator? = entries.firstOrNull { it.symbol == symbol }
    }
}

/**
 * The functions maths and scripts share, named as `kotlin.math` names them, each with the number of arguments it takes;
 * without `random` (a model evaluates the same every time). Trigonometry takes an
 * angle, or a plain number as radians; the inverses give angles. [PI] and [E] are constants: functions of nothing.
 */
enum class MathFunction(val arity: Int, private val symbol: String? = null) {
    SQRT(1),
    CBRT(1),
    SIN(1),
    COS(1),
    TAN(1),
    ASIN(1),
    ACOS(1),
    ATAN(1),
    ATAN2(2),
    SINH(1),
    COSH(1),
    TANH(1),
    ASINH(1),
    ACOSH(1),
    ATANH(1),
    EXP(1),
    LN(1),
    LOG10(1),
    LOG2(1),
    LOG(2),
    POW(2),
    ABS(1),
    SIGN(1),
    FLOOR(1),
    CEIL(1),
    ROUND(1),
    TRUNCATE(1),
    MIN(2),
    MAX(2),
    HYPOT(2),
    PI(0, "PI"),
    E(0, "E"),
    ;

    val written: String get() = symbol ?: name.lowercase()

    /** A constant, written without parentheses: `PI`. */
    val isConstant: Boolean get() = arity == 0

    companion object {
        fun named(text: String): MathFunction? = entries.firstOrNull { it.written == text }
    }
}

/** An expression's value, or why it has none. */
sealed interface Evaluated {
    data class Value(val quantity: Quantity) : Evaluated

    data class Failed(val reason: String) : Evaluated
}

/** Names the expression reads. */
fun Expression.readNames(): Set<String> = when (this) {
    is Expression.Literal -> emptySet()
    is Expression.Name -> setOf(name)
    is Expression.Binary -> left.readNames() + right.readNames()
    is Expression.Negation -> operand.readNames()
    is Expression.Call -> arguments.flatMap { it.readNames() }.toSet()
}

/** The value of the expression, with the values of the names it reads from [values]. */
fun Expression.evaluate(values: (String) -> Quantity?): Evaluated = attempt { valueOf(this, values) }

/** The literal's value in the model's units, computed from its decimal text. */
val Expression.Literal.quantity: Quantity
    get() = unit?.let { Quantity.of(number.toDouble(), it) } ?: Quantity.number(number.toDouble())

/** [left] and [right] combined by the operator, or why they cannot be. */
fun Operator.apply(left: Quantity, right: Quantity): Evaluated = attempt { arithmetic(this, left, right) }

/** The function's value at [arguments], or why it has none. */
fun MathFunction.apply(arguments: List<Quantity>): Evaluated = attempt { function(this, arguments) }

private inline fun attempt(block: () -> Quantity): Evaluated = try {
    Evaluated.Value(block())
} catch (failure: EvaluationFailure) {
    Evaluated.Failed(failure.reason)
}

private class EvaluationFailure(val reason: String) : RuntimeException(reason)

private fun fail(reason: String): Nothing = throw EvaluationFailure(reason)

private fun valueOf(expression: Expression, values: (String) -> Quantity?): Quantity = when (expression) {
    is Expression.Literal -> expression.quantity
    is Expression.Name -> values(expression.name) ?: fail("'${expression.name}' is not defined")
    is Expression.Negation -> -valueOf(expression.operand, values)
    is Expression.Binary -> arithmetic(expression.operator, valueOf(expression.left, values), valueOf(expression.right, values))
    is Expression.Call -> function(expression.function, expression.arguments.map { valueOf(it, values) })
}

private fun arithmetic(operator: Operator, left: Quantity, right: Quantity): Quantity = when (operator) {
    Operator.PLUS -> sameDimension(operator, left, right) { left + right }
    Operator.MINUS -> sameDimension(operator, left, right) { left - right }
    Operator.TIMES -> left * right
    Operator.DIVIDE -> if (right.value == 0.0) fail("division by zero") else left / right
}

private fun sameDimension(operator: Operator, left: Quantity, right: Quantity, result: () -> Quantity): Quantity =
    if (left.dimension == right.dimension) result() else fail("cannot ${operator.verb} ${left.dimension} and ${right.dimension}")

/** [function] at [arguments], as `kotlin.math` computes it: `sqrt` of a negative number is NaN, for what reads it to report. */
private fun function(function: MathFunction, arguments: List<Quantity>): Quantity {
    if (function == MathFunction.PI) return Quantity.number(kotlin.math.PI)
    if (function == MathFunction.E) return Quantity.number(kotlin.math.E)
    val first = arguments.first()
    val second = arguments.getOrNull(1)
    fun plain(value: Quantity) = number(function, value)
    return when (function) {
        MathFunction.SQRT -> root(function, first, SQUARE) { kotlin.math.sqrt(it) }
        MathFunction.CBRT -> root(function, first, CUBE) { kotlin.math.cbrt(it) }
        MathFunction.SIN -> Quantity.number(kotlin.math.sin(angle(function, first)))
        MathFunction.COS -> Quantity.number(kotlin.math.cos(angle(function, first)))
        MathFunction.TAN -> Quantity.number(kotlin.math.tan(angle(function, first)))
        MathFunction.ASIN -> Quantity(kotlin.math.asin(plain(first)), Dimension.ANGLE)
        MathFunction.ACOS -> Quantity(kotlin.math.acos(plain(first)), Dimension.ANGLE)
        MathFunction.ATAN -> Quantity(kotlin.math.atan(plain(first)), Dimension.ANGLE)
        MathFunction.ATAN2 -> Quantity(kotlin.math.atan2(first.value, alike(function, first, second!!).value), Dimension.ANGLE)
        MathFunction.SINH -> Quantity.number(kotlin.math.sinh(plain(first)))
        MathFunction.COSH -> Quantity.number(kotlin.math.cosh(plain(first)))
        MathFunction.TANH -> Quantity.number(kotlin.math.tanh(plain(first)))
        MathFunction.ASINH -> Quantity.number(kotlin.math.asinh(plain(first)))
        MathFunction.ACOSH -> Quantity.number(kotlin.math.acosh(plain(first)))
        MathFunction.ATANH -> Quantity.number(kotlin.math.atanh(plain(first)))
        MathFunction.EXP -> Quantity.number(kotlin.math.exp(plain(first)))
        MathFunction.LN -> Quantity.number(kotlin.math.ln(plain(first)))
        MathFunction.LOG10 -> Quantity.number(kotlin.math.log10(plain(first)))
        MathFunction.LOG2 -> Quantity.number(kotlin.math.log2(plain(first)))
        MathFunction.LOG -> Quantity.number(kotlin.math.log(plain(first), plain(second!!)))
        MathFunction.POW -> power(first, plain(second!!))
        MathFunction.ABS -> Quantity(kotlin.math.abs(first.value), first.dimension)
        MathFunction.SIGN -> Quantity.number(kotlin.math.sign(first.value))
        MathFunction.FLOOR -> Quantity.number(kotlin.math.floor(plain(first)))
        MathFunction.CEIL -> Quantity.number(kotlin.math.ceil(plain(first)))
        MathFunction.ROUND -> Quantity.number(kotlin.math.round(plain(first)))
        MathFunction.TRUNCATE -> Quantity.number(kotlin.math.truncate(plain(first)))
        MathFunction.MIN, MathFunction.MAX -> {
            alike(function, first, second!!)
            val firstWins = if (function == MathFunction.MIN) first.value <= second.value else first.value >= second.value
            if (firstWins) first else second
        }
        MathFunction.HYPOT -> Quantity(kotlin.math.hypot(first.value, alike(function, first, second!!).value), first.dimension)
        MathFunction.PI, MathFunction.E -> error("constants are answered above")
    }
}

private const val SQUARE = 2

private const val CUBE = 3

/** The [degree]th root, of a quantity whose dimension it divides: the side of an area is a length. */
private inline fun root(function: MathFunction, value: Quantity, degree: Int, root: (Double) -> Double): Quantity {
    val (length, angle) = value.dimension.length to value.dimension.angle
    if (length % degree != 0 || angle % degree != 0) fail("cannot take the ${function.written} of ${value.dimension}")
    return Quantity(root(value.value), Dimension(length / degree, angle / degree))
}

/** [base] to the [exponent]: any power of a plain number, a whole power of a length or an angle. */
private fun power(base: Quantity, exponent: Double): Quantity {
    if (base.dimension == Dimension.NONE) return Quantity.number(base.value.pow(exponent))
    if (exponent != kotlin.math.floor(exponent)) fail("a power of ${base.dimension} must be a whole number")
    val whole = exponent.toInt()
    return Quantity(base.value.pow(whole), Dimension(base.dimension.length * whole, base.dimension.angle * whole))
}

private fun angle(function: MathFunction, value: Quantity): Double = when (value.dimension) {
    Dimension.ANGLE, Dimension.NONE -> value.value
    else -> fail("${function.written} expects an angle but got ${value.dimension}")
}

private fun number(function: MathFunction, value: Quantity): Double =
    if (value.dimension == Dimension.NONE) value.value else fail("${function.written} expects a plain number but got ${value.dimension}")

/** [second], when it has [first]'s dimension, as [function] needs. */
private fun alike(function: MathFunction, first: Quantity, second: Quantity): Quantity = if (first.dimension == second.dimension) {
    second
} else {
    fail("${function.written} needs values of one kind, not ${first.dimension} and ${second.dimension}")
}
