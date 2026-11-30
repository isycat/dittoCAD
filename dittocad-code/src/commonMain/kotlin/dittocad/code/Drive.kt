package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Unit
import dittocad.numbers.BigInt
import dittocad.numbers.Rational
import dittocad.numbers.Real

/**
 * How a script's number drives a value the script computes: [size] is that value as the script writes it, with the
 * parameters the same script declares written out, and [control] the literal set when the value is set, the one
 * literal of the value's own kind that the value follows in proportion (`size`, `size * 2`, `size + 2.mm`, `-size / 3`).
 */
data class Drive(val control: Control, val size: Expression) {
    /** Whether the value is the control's number as written: setting one sets the other to the same text. */
    val isDirect: Boolean get() = size is Expression.Literal && size.control == control.id

    /** The value now, exactly, reading the model's parameters from [values]; null where it has no exact value. */
    fun value(values: (String) -> ExactQuantity?): ExactQuantity? = size.exactly(values)

    /**
     * How much the value grows for each millimetre or radian the control's signed number grows, the model's parameters
     * read from [values]; null where it cannot be told, and where the value does not change with the number.
     */
    fun rate(values: (String) -> ExactQuantity?): Double? {
        val (written, unit) = literal ?: return null
        val step = line(values)?.let { (base, step) -> (step.value - base.value) / unit.exact } ?: return null
        return (if (written.negative) -step.toDouble() else step.toDouble()).takeIf { it != 0.0 && it.isFinite() }
    }

    /**
     * What [control] is to be written as for the value to be [wanted], the model's parameters read from [values]: in
     * the unit the literal is written in, exactly. Null where no decimal number gives [wanted] exactly, or the value
     * cannot be told from the parameters.
     */
    fun setting(wanted: ExactQuantity, values: (String) -> ExactQuantity?): ControlValue.Number? {
        val (written, unit) = literal ?: return null
        val (base, step) = line(values) ?: return null
        if (wanted.dimension != base.dimension) return null
        val unsigned = try {
            (wanted.value - base.value) / (step.value - base.value)
        } catch (_: ArithmeticException) {
            return null
        }.rational ?: return null
        val signed = if (written.negative) -unsigned else unsigned
        return signed.abs().decimal()?.let { ControlValue.Number(it, unit, negative = signed.signum < 0) }
    }

    /** The control's number as written, and its unit; null for a number without one. */
    private val literal: Pair<ControlValue.Number, Unit>?
        get() = (control.value as? ControlValue.Number)?.let { number -> number.unit?.let { number to it } }

    /** The value with the literal's number at nothing and at one of its unit: the line it moves along. */
    private fun line(values: (String) -> ExactQuantity?): Pair<ExactQuantity, ExactQuantity>? {
        val unit = literal?.second ?: return null
        fun at(number: Real) = size.replacing(control.id, Expression.Name(UNKNOWN)).exactly { name ->
            if (name == UNKNOWN) ExactQuantity(number * unit.exact, unit.dimension) else values(name)
        }
        return at(Real.ZERO)?.let { base -> at(Real.ONE)?.let { base to it } }
    }

    private companion object {
        // No script can declare this name: it holds a character no identifier may.
        const val UNKNOWN = "\u0000unknown"
    }
}

/**
 * The number that drives [size] of the primitive named [primitive] (the stem of its faces' names, as `block.box0`), as
 * [driving] finds it. Null when no extrusion has that name or no number of the script drives the size.
 */
fun Script.driving(primitive: String, size: Size): Drive? {
    val extrusion = declarations.bodies.flatMap { it.solid.extrusions }.firstOrNull { it.name == primitive } ?: return null
    return when (size) {
        Size.HEIGHT -> extrusion.distance
        Size.WIDTH -> (extrusion.profile as? Profile.Rectangle)?.width
        Size.DEPTH -> (extrusion.profile as? Profile.Rectangle)?.height
        Size.RADIUS -> when (val profile = extrusion.profile) {
            is Profile.Circle -> profile.radius
            is Profile.Polygon -> profile.radius
            else -> null
        }
    }?.let(::driving)
}

/**
 * The number that drives [value], an expression of this script: of the literals of [value]'s own kind it follows in
 * proportion, through the parameters this script declares, a parameter's own value first, then a top-level `val`'s,
 * then any other, each in the order the source has them. Null where it follows none: a computed value of the model's
 * parameters alone, a number under a function, a product of two of them, a divisor.
 */
fun Script.driving(value: Expression): Drive? {
    val declared = declarations.parameters.associate { it.name to it.value }
    val size = value.writtenOut(declared, emptySet()) ?: return null
    val byId = controls.associateBy { it.id }
    val kind = dimensionOf(size, byId) ?: return null
    return size.literals().mapNotNull { byId[it] }.distinct()
        .filter { (it.type as? ControlType.Measure)?.dimension == kind && size.isLinearIn(it.id) }
        .minWithOrNull(compareBy<Control> { it.origin.ordinal }.thenBy { it.span.start })
        ?.let { Drive(it, size) }
}

/** The dimension of [size], by the kind of its controls and units; null where it cannot be told without evaluating it. */
private fun dimensionOf(size: Expression, controls: Map<ControlId, Control>): Dimension? = when (size) {
    is Expression.Literal -> size.unit?.dimension ?: Dimension.NONE
    is Expression.Negation -> dimensionOf(size.operand, controls)
    is Expression.Binary -> {
        val (left, right) = dimensionOf(size.left, controls) to dimensionOf(size.right, controls)
        when (size.operator) {
            Operator.PLUS, Operator.MINUS -> left ?: right
            Operator.TIMES -> if (left != null && right != null) left + right else null
            Operator.DIVIDE -> if (left != null && right != null) left - right else null
        }
    }
    is Expression.Name, is Expression.Call -> null
}

/** This expression with each name of [declared] written out as its value; null where the names read themselves. */
private fun Expression.writtenOut(declared: Map<String, Expression>, reading: Set<String>): Expression? = when (this) {
    is Expression.Literal -> this
    is Expression.Name -> when (name) {
        in reading -> null
        in declared -> declared.getValue(name).writtenOut(declared, reading + name)
        else -> this
    }
    is Expression.Negation -> operand.writtenOut(declared, reading)?.let(Expression::Negation)
    is Expression.Binary -> {
        val (writtenLeft, writtenRight) = left.writtenOut(declared, reading) to right.writtenOut(declared, reading)
        if (writtenLeft == null || writtenRight == null) null else copy(left = writtenLeft, right = writtenRight)
    }
    is Expression.Call -> arguments.map { it.writtenOut(declared, reading) ?: return null }.let { copy(arguments = it) }
}

/** The controls of the literals in this expression, in the order it reads them. */
private fun Expression.literals(): List<ControlId> = when (this) {
    is Expression.Literal -> listOfNotNull(control)
    is Expression.Name -> emptyList()
    is Expression.Negation -> operand.literals()
    is Expression.Binary -> left.literals() + right.literals()
    is Expression.Call -> arguments.flatMap { it.literals() }
}

private operator fun Expression.contains(control: ControlId): Boolean = control in literals()

/**
 * Whether this expression is a rational function of the literal [control] of the first degree, a times it plus b: it
 * is reached through sums, differences, signs, products with what does not hold it, and quotients by what does not.
 */
private fun Expression.isLinearIn(control: ControlId): Boolean = when (this) {
    is Expression.Literal, is Expression.Name -> true
    is Expression.Negation -> operand.isLinearIn(control)
    is Expression.Call -> control !in this
    is Expression.Binary -> when (operator) {
        Operator.PLUS, Operator.MINUS -> left.isLinearIn(control) && right.isLinearIn(control)
        Operator.TIMES -> !(control in left && control in right) && left.isLinearIn(control) && right.isLinearIn(control)
        Operator.DIVIDE -> control !in right && left.isLinearIn(control)
    }
}

/** This expression with every literal of [control] replaced by [by]. */
private fun Expression.replacing(control: ControlId, by: Expression): Expression = when (this) {
    is Expression.Literal -> if (this.control == control) by else this
    is Expression.Name -> this
    is Expression.Negation -> Expression.Negation(operand.replacing(control, by))
    is Expression.Binary -> copy(left = left.replacing(control, by), right = right.replacing(control, by))
    is Expression.Call -> copy(arguments = arguments.map { it.replacing(control, by) })
}

/** This non-negative number written in decimal, exactly; null where its decimal does not end, as a third's does not. */
internal fun Rational.decimal(): Decimal? {
    val twos = denominator.factors(TWO)
    val fives = twos.first.factors(FIVE)
    if (fives.first != BigInt.ONE) return null
    val places = maxOf(twos.second, fives.second)
    val digits = (numerator.abs() * BigInt.TEN.pow(places) / denominator).toString().padStart(places + 1, '0')
    val whole = digits.dropLast(places)
    val fraction = digits.takeLast(places).trimEnd('0')
    return Decimal.of(if (fraction.isEmpty()) whole else "$whole.$fraction")
}

/** This number with every factor [factor] taken out, and how many there were. */
private tailrec fun BigInt.factors(factor: BigInt, count: Int = 0): Pair<BigInt, Int> {
    val (quotient, remainder) = divRem(factor)
    return if (remainder.isZero) quotient.factors(factor, count + 1) else this to count
}

private fun BigInt.pow(exponent: Int): BigInt = (1..exponent).fold(BigInt.ONE) { power, _ -> power * this }

private val TWO = BigInt.of(2)
private val FIVE = BigInt.of(5)
