package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit

/**
 * The expression with a unit written out on each bare number added to or taken from a quantity that has a dimension:
 * in `thickness + 5`, with `thickness` a length, the 5 is taken in [unitOf] a length, so the expression is kept as
 * `thickness + 5 mm`. Evaluation stays strict: a length plus a plain number is refused; this is how a definition is
 * written before it is kept. [values] gives the names' values; a side that cannot be evaluated is left as written.
 */
fun Expression.withUnitsWritten(values: (String) -> Quantity?, unitOf: (Dimension) -> Unit?): Expression = when (this) {
    is Expression.Literal, is Expression.Name -> this
    is Expression.Negation -> Expression.Negation(operand.withUnitsWritten(values, unitOf))
    is Expression.Call -> Expression.Call(function, arguments.map { it.withUnitsWritten(values, unitOf) })
    is Expression.Binary -> {
        val (left, right) = left.withUnitsWritten(values, unitOf) to right.withUnitsWritten(values, unitOf)
        when (operator) {
            Operator.PLUS, Operator.MINUS ->
                Expression.Binary(operator, left.inUnitOf(right, values, unitOf), right.inUnitOf(left, values, unitOf))
            Operator.TIMES, Operator.DIVIDE -> Expression.Binary(operator, left, right)
        }
    }
}

/** This, if it is a bare number (with its sign), in the unit [unitOf] gives for the dimension of [other]. */
private fun Expression.inUnitOf(other: Expression, values: (String) -> Quantity?, unitOf: (Dimension) -> Unit?): Expression {
    val bare = (((this as? Expression.Negation)?.operand ?: this) as? Expression.Literal)?.takeIf { it.unit == null }
    val unit = bare?.let { (other.evaluate(values) as? Evaluated.Value)?.quantity?.dimension }?.let(unitOf)
    val written = unit?.let { bare.copy(unit = it) } ?: return this
    return if (this is Expression.Negation) Expression.Negation(written) else written
}

/**
 * A sum or product of bare numbers alone, taken in [unit]: `20 + 4` as `20 mm + 4 mm`, `10 * 2` as `10 mm * 2`. Null
 * where it holds a name, a function or a unit, which say themselves what they are.
 */
fun Expression.takenIn(unit: Unit): Expression? = when (this) {
    is Expression.Literal -> if (this.unit == null) copy(unit = unit) else null
    is Expression.Negation -> operand.takenIn(unit)?.let(Expression::Negation)
    is Expression.Name, is Expression.Call -> null
    is Expression.Binary -> {
        val second = right.takenIn(unit)
        val sums = operator == Operator.PLUS || operator == Operator.MINUS
        left.takenIn(unit)?.takeIf { second != null }?.let { Expression.Binary(operator, it, if (sums) checkNotNull(second) else right) }
    }
}
