package dittocad.model.code

import dittocad.model.units.Quantity
import dittocad.model.units.format

/**
 * A number written in a program that a visual control can show and change. Editing it rewrites only those digits,
 * so the program keeps its structure, names, comments and formatting.
 */
data class Control(
    val id: String,
    val label: String,
    val value: Quantity,
    val numberSpan: Span,
    val literal: NumberLiteral,
)

/** Every literal number of [program], in source order: a parameter declared as a plain literal is named after itself. */
fun controlsOf(program: Program): List<Control> = program.statements.flatMap { statement ->
    val value = when (statement) {
        is ParamDeclaration -> statement.value
        is LetDeclaration -> statement.value
        is BodyDeclaration -> statement.value
        is FunctionDeclaration -> statement.body
    }
    if (statement is ParamDeclaration && value is NumberLiteral) {
        listOf(control(statement.name, statement.name, value))
    } else {
        literalsIn(value, null).mapIndexed { index, (literal, role) ->
            control("${statement.name}#$index", listOfNotNull(statement.name, role).joinToString(" "), literal)
        }
    }
}

private fun control(id: String, label: String, literal: NumberLiteral) = Control(
    id,
    label,
    literal.unit?.let { Quantity.of(literal.value, it) } ?: Quantity.number(literal.value),
    literal.numberSpan,
    literal,
)

/** Literal numbers in source order, each with the built-in parameter it is passed as, where it is passed directly. */
private fun literalsIn(expression: Expr, role: String?): List<Pair<NumberLiteral, String?>> = when (expression) {
    is NumberLiteral -> listOf(expression to role)
    is Name -> emptyList()
    is Call -> expression.arguments.flatMapIndexed { index, argument ->
        val parameter = argument.name ?: Interpreter.SIGNATURES[expression.callee]?.getOrNull(index)
        literalsIn(argument.value, parameter?.let { "${expression.callee}.$it" })
    }
    is Binary -> literalsIn(expression.left, null) + literalsIn(expression.right, null)
    is Negation -> literalsIn(expression.operand, null)
    is ListLiteral -> expression.items.flatMap { literalsIn(it, null) }
    is ForEach -> literalsIn(expression.from, null) +
        literalsIn(expression.until, null) +
        literalsIn(expression.body, null)
}

/** The program's source with control [id] set to [value], written in the unit the literal already uses. */
fun Program.withControl(id: String, value: Quantity): String {
    val control = controlsOf(this).firstOrNull { it.id == id } ?: error("no control '$id' in the program")
    val unit = control.literal.unit
    require(value.dimension == control.value.dimension) {
        "control '$id' holds ${control.value.dimension}, not ${value.dimension}"
    }
    val written = format(if (unit == null) value.value else value.inUnit(unit))
    return source.substring(0, control.numberSpan.start) + written + source.substring(control.numberSpan.end)
}

/**
 * The control that sets argument [parameter] of the [ordinal]th primitive [kind] call of declaration [declaration]:
 * the literal passed there, or the parameter whose name is passed there. Null when the argument is computed.
 */
fun Program.controlDriving(declaration: String, kind: String, ordinal: Int, parameter: String): Control? {
    val statement = statements.firstOrNull { it.name == declaration } as? BodyDeclaration ?: return null
    val call = callsOf(statement.value).filter { it.callee == kind }.getOrNull(ordinal) ?: return null
    val index = Interpreter.SIGNATURES[kind]?.indexOf(parameter) ?: return null
    val argument = call.arguments.firstOrNull { it.name == parameter } ?: call.arguments.getOrNull(index) ?: return null
    val controls = controlsOf(this)
    return when (val value = argument.value) {
        is NumberLiteral -> controls.firstOrNull { it.literal === value }
        is Name -> controls.firstOrNull { it.id == value.name }
        else -> null
    }
}

private fun callsOf(expression: Expr): List<Call> = when (expression) {
    is Call -> expression.arguments.flatMap { callsOf(it.value) } + expression
    is Binary -> callsOf(expression.left) + callsOf(expression.right)
    is Negation -> callsOf(expression.operand)
    is ListLiteral -> expression.items.flatMap(::callsOf)
    is ForEach -> callsOf(expression.body)
    is NumberLiteral, is Name -> emptyList()
}
