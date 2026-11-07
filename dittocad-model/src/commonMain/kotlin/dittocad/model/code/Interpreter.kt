package dittocad.model.code

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.units.Dimension
import dittocad.model.units.Quantity
import dittocad.model.units.format
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A value a program computes. */
sealed interface Value {
    val description: String

    data class Number(val quantity: Quantity) : Value {
        override val description: String get() = quantity.dimension.toString()
    }

    data class Solid(val body: Body) : Value {
        override val description: String get() = "a solid"
    }

    data class Items(val items: List<Value>) : Value {
        override val description: String get() = "a list"
    }
}

/** What a program declared: its parameters' values and its bodies, or the diagnostic that stopped it. */
data class ProgramResult(
    val parameters: Map<String, Quantity>,
    val bodies: Map<String, Body>,
    val diagnostic: CodeDiagnostic?,
    val steps: Int,
)

/** Solids computed by earlier runs, keyed by everything that decided them, so an edit recomputes only what it touches. */
class CodeMemo {
    private val solids = HashMap<String, Body>()
    private val usedThisRun = HashSet<String>()
    private val usedLastRun = HashSet<String>()
    var hits = 0
        private set
    var misses = 0
        private set

    /** How many solids the memo holds: never more than the last two runs used. */
    val size: Int get() = solids.size

    internal fun solid(key: String, compute: () -> Body): Body {
        usedThisRun += key
        solids[key]?.let {
            hits++
            return it
        }
        misses++
        return compute().also { solids[key] = it }
    }

    /** Ends a run: keeps what this run and the one before used, so undoing an edit is free, and drops the rest. */
    internal fun endRun() {
        solids.keys.retainAll(usedThisRun + usedLastRun)
        usedLastRun.clear()
        usedLastRun += usedThisRun
        usedThisRun.clear()
    }
}

/**
 * Runs a program. It reads [inputs], the model's parameters, and may not write anything but its own declarations; it
 * has no access to files, time or randomness, and stops after [maxSteps], so evaluation is deterministic and bounded.
 * Faces of the solids it makes are named `<scope>/<declaration>.<primitive><n>.<role>`.
 */
class Interpreter(
    private val scope: String,
    private val inputs: Map<String, Quantity> = emptyMap(),
    private val memo: CodeMemo = CodeMemo(),
    private val tolerance: Tolerance = Tolerance.DEFAULT,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
) {
    private val globals = HashMap<String, Pair<Value, String>>()
    private val functions = HashMap<String, FunctionDeclaration>()
    private var steps = 0
    private var depth = 0
    private var primitives = 0
    private var declaration = ""

    fun run(program: Program): ProgramResult {
        val parameters = LinkedHashMap<String, Quantity>()
        val bodies = LinkedHashMap<String, Body>()
        val failure = try {
            for (statement in program.statements) {
                if (statement.name in
                    inputs
                ) {
                    codeError("'${statement.name}' is already a model parameter", statement.nameSpan)
                }
                declaration = statement.name
                primitives = 0
                when (statement) {
                    is FunctionDeclaration -> functions[statement.name] = statement
                    is ParamDeclaration -> parameters[statement.name] =
                        quantity(define(statement, statement.value), statement.value)
                    is LetDeclaration -> define(statement, statement.value)
                    is BodyDeclaration -> bodies[statement.name] =
                        solid(define(statement, statement.value), statement.value)
                }
            }
            null
        } catch (failure: CodeException) {
            failure.diagnostic
        }
        memo.endRun()
        return ProgramResult(parameters, bodies, failure, steps)
    }

    /** Evaluates a standalone expression of quantities, as a parameter's value. */
    fun evaluate(expression: Expr): Quantity = quantity(eval(expression, emptyMap()), expression)

    private fun define(statement: Statement, value: Expr): Value {
        val key = "${statement.name}=${keyText(value, emptyMap())}"
        val result = if (producesSolid(value)) {
            Value.Solid(
                memo.solid("$scope|$key") {
                    solid(eval(value, emptyMap()), value)
                },
            )
        } else {
            eval(value, emptyMap())
        }
        globals[statement.name] = result to key
        return result
    }

    private fun producesSolid(expression: Expr): Boolean = expression is Call && expression.callee in SOLID_BUILDERS

    /** The text of [expression] with every name it reads replaced by what decided that name's value. */
    private fun keyText(expression: Expr, locals: Map<String, Value>): String = when (expression) {
        is NumberLiteral -> "${expression.value}${expression.unit?.symbol.orEmpty()}"
        is Name -> locals[expression.name]?.let(::fingerprint)
            ?: globals[expression.name]?.second?.let { "(${expression.name}:$it)" }
            ?: inputs[expression.name]?.let { "(${expression.name}=$it)" }
            ?: expression.name
        is Call -> "${expression.callee}${functions[expression.callee]?.let {
            "{${it.span}:${it.body.span}}"
        }.orEmpty()}(" +
            expression.arguments.joinToString(",") { "${it.name.orEmpty()}:${keyText(it.value, locals)}" } +
            ")"
        is Binary -> "(${keyText(expression.left, locals)}${expression.operator}${keyText(expression.right, locals)})"
        is Negation -> "-(${keyText(expression.operand, locals)})"
        is ListLiteral -> expression.items.joinToString(",", "[", "]") { keyText(it, locals) }
        is ForEach -> "for ${expression.variable} in ${keyText(
            expression.from,
            locals,
        )} until ${keyText(expression.until, locals)} " +
            "{${keyText(expression.body, locals - expression.variable)}}"
    }

    private fun fingerprint(value: Value): String = when (value) {
        is Value.Number -> value.quantity.toString()
        is Value.Solid -> "solid@${value.body.hashCode()}"
        is Value.Items -> value.items.joinToString(",", "[", "]", transform = ::fingerprint)
    }

    private fun eval(expression: Expr, locals: Map<String, Value>): Value {
        if (++steps > maxSteps) codeError("the program ran for more than $maxSteps steps", expression.span)
        return when (expression) {
            is NumberLiteral -> Value.Number(
                expression.unit?.let { Quantity.of(expression.value, it) } ?: Quantity.number(expression.value),
            )
            is Name -> locals[expression.name]
                ?: globals[expression.name]?.first
                ?: inputs[expression.name]?.let(Value::Number)
                ?: codeError("'${expression.name}' is not defined before this point", expression.span)
            is Binary -> arithmetic(expression, locals)
            is Negation -> Value.Number(-quantity(eval(expression.operand, locals), expression.operand))
            is ListLiteral -> Value.Items(expression.items.map { eval(it, locals) })
            is ForEach -> repeat(expression, locals)
            is Call -> call(expression, locals)
        }
    }

    private fun arithmetic(expression: Binary, locals: Map<String, Value>): Value {
        val left = quantity(eval(expression.left, locals), expression.left)
        val right = quantity(eval(expression.right, locals), expression.right)
        val sameDimension = left.dimension == right.dimension
        return Value.Number(
            when (expression.operator) {
                '+' -> if (sameDimension) left + right else mismatch("add", left, right, expression)
                '-' -> if (sameDimension) left - right else mismatch("subtract", left, right, expression)
                '*' -> left * right
                else -> if (right.value == 0.0) codeError("division by zero", expression.right.span) else left / right
            },
        )
    }

    private fun mismatch(verb: String, left: Quantity, right: Quantity, at: Expr): Nothing =
        codeError("cannot $verb ${right.dimension} and ${left.dimension}", at.span)

    private fun repeat(expression: ForEach, locals: Map<String, Value>): Value {
        val from = wholeNumber(eval(expression.from, locals), expression.from)
        val until = wholeNumber(eval(expression.until, locals), expression.until)
        if (until - from >
            MAX_ITEMS
        ) {
            codeError("a loop of ${until - from} steps is longer than $MAX_ITEMS", expression.span)
        }
        return Value.Items(
            (from until until).map { i ->
                eval(
                    expression.body,
                    locals + (expression.variable to Value.Number(Quantity.number(i.toDouble()))),
                )
            },
        )
    }

    private fun wholeNumber(value: Value, at: Expr): Int {
        val quantity = quantity(value, at)
        if (quantity.dimension != Dimension.NONE || quantity.value != kotlin.math.floor(quantity.value)) {
            codeError("expected a whole number but got $quantity", at.span)
        }
        return quantity.value.toInt()
    }

    private fun call(call: Call, locals: Map<String, Value>): Value {
        functions[call.callee]?.let { return callFunction(it, call, locals) }
        val arguments = call.arguments.map { eval(it.value, locals) }
        return builtin(call, arguments)
    }

    private fun callFunction(function: FunctionDeclaration, call: Call, locals: Map<String, Value>): Value {
        if (call.arguments.size != function.parameters.size) {
            codeError(
                "'${function.name}' takes ${function.parameters.size} argument(s), not ${call.arguments.size}",
                call.span,
            )
        }
        if (++depth > MAX_DEPTH) codeError("calls nest deeper than $MAX_DEPTH", call.span)
        val bound = function.parameters.zip(call.arguments.map { eval(it.value, locals) }).toMap()
        return eval(function.body, bound).also { depth-- }
    }

    private fun builtin(call: Call, values: List<Value>): Value {
        val signature = SIGNATURES[call.callee] ?: codeError("there is no function '${call.callee}'", call.calleeSpan)
        val arguments = Arguments(call, signature, values)
        return when (call.callee) {
            "box" -> primitive("box", call) { name ->
                Solids.box(
                    Vec3(arguments.length("width"), arguments.length("depth"), arguments.length("height")),
                    name,
                    Frame.WORLD,
                    tolerance,
                )
            }
            "cylinder" -> primitive("cylinder", call) { name ->
                Solids.cylinder(arguments.length("radius"), arguments.length("height"), name, Frame.WORLD, tolerance)
            }
            "move" -> {
                val offset = Vec3(arguments.length("x"), arguments.length("y"), arguments.length("z"))
                Value.Solid(arguments.solid("solid").transformed(Transform.translation(offset)))
            }
            "rotateZ" -> Value.Solid(
                arguments.solid("solid").transformed(Transform.rotation(Vec3.Z, arguments.angle("angle"))),
            )
            "union" -> Value.Solid(fold(solids(values, call), call) { a, b -> Booleans.union(a, b, tolerance) })
            "subtract" -> {
                val tools = solids(values.drop(1), call)
                Value.Solid(
                    fold(listOf(arguments.solid("target")) + tools, call) { a, b ->
                        Booleans.subtract(a, b, tolerance)
                    },
                )
            }
            "intersect" -> Value.Solid(fold(solids(values, call), call) { a, b -> Booleans.intersect(a, b, tolerance) })
            else -> Value.Number(math(call.callee, arguments))
        }
    }

    private fun math(name: String, arguments: Arguments): Quantity {
        val first = arguments.quantity(0)
        return when (name) {
            "sqrt" -> {
                if (first.dimension.length % 2 != 0 || first.dimension.angle % 2 != 0) {
                    codeError("cannot take the square root of ${first.dimension}", arguments.call.span)
                }
                Quantity(sqrt(first.value), Dimension(first.dimension.length / 2, first.dimension.angle / 2))
            }
            "sin" -> Quantity.number(sin(arguments.angle("angle")))
            "cos" -> Quantity.number(cos(arguments.angle("angle")))
            "abs" -> Quantity(abs(first.value), first.dimension)
            else -> {
                val second = arguments.quantity(1)
                if (second.dimension != first.dimension) mismatch("compare", first, second, arguments.call)
                val firstWins = if (name == "min") first.value <= second.value else first.value >= second.value
                if (firstWins) first else second
            }
        }
    }

    /** A built-in call's argument values, found by parameter name whether passed by position or by name. */
    private inner class Arguments(
        val call: Call,
        private val signature: List<String>,
        private val values: List<Value>,
    ) {
        init {
            if (signature.lastOrNull() != VARIADIC && values.size != signature.size) {
                codeError(
                    "'${call.callee}' takes ${signature.size} argument(s): ${signature.joinToString()}",
                    call.span,
                )
            }
        }

        private fun index(parameter: String): Int {
            val named = call.arguments.indexOfFirst { it.name == parameter }
            return if (named >= 0) named else signature.indexOf(parameter)
        }

        fun quantity(index: Int): Quantity = quantity(values[index], call.arguments[index].value)

        fun solid(parameter: String): Body = index(parameter).let { solid(values[it], call.arguments[it].value) }

        fun length(parameter: String): Double = dimensioned(parameter, Dimension.LENGTH)

        fun angle(parameter: String): Double = dimensioned(parameter, Dimension.ANGLE)

        private fun dimensioned(parameter: String, dimension: Dimension): Double {
            val index = index(parameter)
            val at = call.arguments[index].value
            val quantity = quantity(values[index], at)
            if (quantity.dimension != dimension) {
                val got = "${quantity.dimension} (${format(quantity.value)})"
                codeError("'${call.callee}' expects $dimension for '$parameter' but got $got", at.span)
            }
            return quantity.value
        }
    }

    private fun primitive(kind: String, call: Call, make: (String) -> Outcome<Body>): Value.Solid {
        val name = "$scope/$declaration.$kind${primitives++}"
        return when (val outcome = make(name)) {
            is Outcome.Done -> Value.Solid(outcome.value)
            is Outcome.Failed -> codeError(outcome.failure.message, call.span)
        }
    }

    private fun fold(solids: List<Body>, call: Call, operation: (Body, Body) -> Outcome<Body>): Body = solids.reduce {
            a,
            b,
        ->
        when (val outcome = operation(a, b)) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> codeError("${call.callee} failed: ${outcome.failure.message}", call.span)
        }
    }

    private fun solids(values: List<Value>, call: Call): List<Body> {
        val flat = values.flatMap { if (it is Value.Items) it.items else listOf(it) }
        if (flat.isEmpty()) codeError("'${call.callee}' needs at least one solid", call.span)
        return flat.mapIndexed { index, value ->
            val at = call.arguments.getOrElse(index) { call.arguments.last() }.value
            (value as? Value.Solid)?.body ?: codeError("expected a solid but got ${value.description}", at.span)
        }
    }

    private fun quantity(value: Value, at: Expr): Quantity =
        (value as? Value.Number)?.quantity ?: codeError("expected a number but got ${value.description}", at.span)

    private fun solid(value: Value, at: Expr): Body =
        (value as? Value.Solid)?.body ?: codeError("expected a solid but got ${value.description}", at.span)

    companion object {
        const val DEFAULT_MAX_STEPS = 1_000_000
        private const val MAX_DEPTH = 256
        private const val MAX_ITEMS = 10_000
        private const val VARIADIC = "..."

        /** Parameter names of every built-in function, in order; variadic ones end with [VARIADIC]. */
        val SIGNATURES: Map<String, List<String>> = mapOf(
            "box" to listOf("width", "depth", "height"),
            "cylinder" to listOf("radius", "height"),
            "move" to listOf("solid", "x", "y", "z"),
            "rotateZ" to listOf("solid", "angle"),
            "union" to listOf(VARIADIC),
            "subtract" to listOf("target", VARIADIC),
            "intersect" to listOf(VARIADIC),
            "sqrt" to listOf("value"),
            "sin" to listOf("angle"),
            "cos" to listOf("angle"),
            "abs" to listOf("value"),
            "min" to listOf("a", "b"),
            "max" to listOf("a", "b"),
        )

        private val SOLID_BUILDERS = setOf("box", "cylinder", "move", "rotateZ", "union", "subtract", "intersect")
    }
}
