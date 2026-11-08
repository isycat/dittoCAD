package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit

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

/** The functions maths and scripts share, each with the number of arguments it takes. */
enum class MathFunction(val arity: Int) {
    SQRT(1),
    SIN(1),
    COS(1),
    ABS(1),
    MIN(2),
    MAX(2),
    ;

    val written: String get() = name.lowercase()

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

private fun function(function: MathFunction, arguments: List<Quantity>): Quantity {
    val first = arguments.first()
    return when (function) {
        MathFunction.SQRT -> {
            val (length, angle) = first.dimension.length to first.dimension.angle
            if (length % 2 != 0 || angle % 2 != 0) fail("cannot take the square root of ${first.dimension}")
            Quantity(kotlin.math.sqrt(first.value), Dimension(length / 2, angle / 2))
        }
        MathFunction.SIN -> Quantity.number(kotlin.math.sin(angle(function, first)))
        MathFunction.COS -> Quantity.number(kotlin.math.cos(angle(function, first)))
        MathFunction.ABS -> Quantity(kotlin.math.abs(first.value), first.dimension)
        MathFunction.MIN, MathFunction.MAX -> {
            val second = arguments[1]
            if (first.dimension != second.dimension) fail("cannot compare ${first.dimension} and ${second.dimension}")
            val firstWins = if (function == MathFunction.MIN) first.value <= second.value else first.value >= second.value
            if (firstWins) first else second
        }
    }
}

private fun angle(function: MathFunction, value: Quantity): Double =
    if (value.dimension == Dimension.ANGLE) value.value else fail("${function.written} expects an angle but got ${value.dimension}")
