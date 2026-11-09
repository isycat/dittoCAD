package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.DoubleValue
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import com.sunnychung.lib.multiplatform.kotlite.model.IntValue
import com.sunnychung.lib.multiplatform.kotlite.model.LongValue
import com.sunnychung.lib.multiplatform.kotlite.model.NumberValue
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.MathFunction
import dittocad.code.Operator
import dittocad.code.apply
import dittocad.code.units.Quantity

/**
 * The maths a script calls without importing anything, named as `kotlin.math` names it ([MathFunction]): over plain
 * numbers as Kotlin's, and over lengths and angles where a function means something for them. Trigonometry takes an
 * angle (or radians); the inverses give angles. Every result is exact: a number carries its definition, `sqrt(2.0)`,
 * and a length or an angle its expression, so `10.mm * sin(30.deg)` reaches the model as written. A number the script
 * computed in binary still computes, and only reaching the model refuses it.
 */
internal class ScriptMaths(private val slot: RunSlot) {
    private val run: ScriptRun get() = slot.run

    /** `PI` and `E`. */
    val constants: List<GlobalProperty> = listOf(MathFunction.PI, MathFunction.E).map { constant ->
        GlobalProperty(API_POSITION, constant.written, DOUBLE, isMutable = false, getter = { interpreter ->
            number(constant, emptyList(), interpreter)
        })
    }

    val functions: List<CustomFunctionDefinition> = numbers() + wholeNumbers() + angles() + lengths() + areasAndVolumes()

    /** Kotlin's functions of plain numbers, a `Double` each. */
    private fun numbers(): List<CustomFunctionDefinition> = PLAIN.map { function ->
        val parameters = (1..function.arity).map { "x$it" to DOUBLE }
        global(function.written, DOUBLE, parameters) { i, args -> number(function, args, i) }
    } + listOf(DOUBLE, INT).map { exponent ->
        member(DOUBLE, "pow", DOUBLE, listOf("x" to exponent)) { i, base, args -> number(MathFunction.POW, listOf(base) + args, i) }
    }

    /** `abs`, `min` and `max` of whole numbers, whole numbers again as Kotlin's are. */
    private fun wholeNumbers(): List<CustomFunctionDefinition> = listOf(INT, LONG).flatMap { type ->
        fun whole(value: Long, interpreter: Interpreter): RuntimeValue =
            if (type == INT) IntValue(value.toInt(), interpreter.symbolTable()) else LongValue(value, interpreter.symbolTable())
        fun RuntimeValue.whole(): Long = ((this as NumberValue<*>).value).toLong()
        listOf(
            global("abs", type, listOf("x" to type)) { i, args -> whole(kotlin.math.abs(args[0].whole()), i) },
            global("min", type, listOf("a" to type, "b" to type)) { i, args -> whole(minOf(args[0].whole(), args[1].whole()), i) },
            global("max", type, listOf("a" to type, "b" to type)) { i, args -> whole(maxOf(args[0].whole(), args[1].whole()), i) },
        )
    }

    /** Trigonometry of angles, the inverses giving angles, and the ratio of two angles. */
    private fun angles(): List<CustomFunctionDefinition> {
        val angle = ScriptType.ANGLE.written
        return listOf(MathFunction.SIN, MathFunction.COS, MathFunction.TAN).map { function ->
            global(function.written, DOUBLE, listOf("angle" to angle)) { i, args -> number(function, args, i) }
        } + listOf(MathFunction.ASIN, MathFunction.ACOS, MathFunction.ATAN, MathFunction.ATAN2).map { function ->
            val parameters = if (function.arity == 1) listOf("x" to DOUBLE) else listOf("y" to DOUBLE, "x" to DOUBLE)
            global(function.written, angle, parameters) { i, args -> wrap(ScriptType.ANGLE, measured(function, args, i), i) }
        } + ratio(ScriptType.ANGLE) + sign(ScriptType.ANGLE)
    }

    /** What lengths have: the hypotenuse, the angle of a direction, a sign, and the ratio of two lengths. */
    private fun lengths(): List<CustomFunctionDefinition> {
        val length = ScriptType.LENGTH.written
        return listOf(
            global(MathFunction.HYPOT.written, length, listOf("x" to length, "y" to length)) { i, args ->
                wrap(ScriptType.LENGTH, measured(MathFunction.HYPOT, args, i), i)
            },
            global(MathFunction.ATAN2.written, ScriptType.ANGLE.written, listOf("y" to length, "x" to length)) { i, args ->
                wrap(ScriptType.ANGLE, measured(MathFunction.ATAN2, args, i), i)
            },
        ) + ratio(ScriptType.LENGTH) + sign(ScriptType.LENGTH)
    }

    /** The side of an area, `sqrt(area)`, and of a volume, `cbrt(volume)`, both lengths; the ratio of two of either. */
    private fun areasAndVolumes(): List<CustomFunctionDefinition> = listOf(
        MathFunction.SQRT to ScriptType.AREA,
        MathFunction.CBRT to ScriptType.VOLUME,
    ).flatMap { (root, type) ->
        listOf(
            global(root.written, ScriptType.LENGTH.written, listOf("x" to type.written)) { i, args ->
                wrap(ScriptType.LENGTH, measured(root, args, i), i)
            },
            ratio(type),
            sign(type),
        )
    }

    /** `a / b` of two measures alike, two lengths or two areas: the plain number one is of the other, exactly. */
    private fun ratio(type: ScriptType) = operator(type.written, "div", DOUBLE, type.written) { i, a, args ->
        val (top, bottom) = measure(a) to measure(args[0])
        val value = evaluated(Operator.DIVIDE.apply(top.quantity, bottom.quantity), i)
        DoubleValue(value.value, i.symbolTable(), definition = Expression.Binary(Operator.DIVIDE, top.expression, bottom.expression))
    }

    private fun sign(type: ScriptType) = global(MathFunction.SIGN.written, DOUBLE, listOf("x" to type.written)) { i, args ->
        number(MathFunction.SIGN, args, i)
    }

    /**
     * [function] of [arguments], a plain number: defined as the call where every argument is exact, binary where the
     * script computed one in binary.
     */
    private fun number(function: MathFunction, arguments: List<RuntimeValue>, interpreter: Interpreter): DoubleValue {
        val exact = arguments.map(::exactly)
        val value = evaluated(function.apply(arguments.map(::quantity)), interpreter)
        val definition = if (exact.all { it != null }) Expression.Call(function, exact.filterNotNull()) else null
        return DoubleValue(value.value, interpreter.symbolTable(), definition = definition)
    }

    /** [function] of [arguments], a length or an angle, exact: an argument the script computed in binary is refused. */
    private fun measured(function: MathFunction, arguments: List<RuntimeValue>, interpreter: Interpreter): Measure {
        val exact = arguments.map { argument -> exactly(argument) ?: run.number(argument, interpreter).first }
        return Measure(Expression.Call(function, exact), evaluated(function.apply(arguments.map(::quantity)), interpreter))
    }

    private fun exactly(value: RuntimeValue): Expression? = if (value is NumberValue<*>) run.exactly(value) else measure(value).expression

    private fun quantity(value: RuntimeValue): Quantity =
        if (value is NumberValue<*>) Quantity.number(value.value.toDouble()) else measure(value).quantity

    private fun evaluated(result: Evaluated, interpreter: Interpreter): Quantity = when (result) {
        is Evaluated.Value -> result.quantity
        is Evaluated.Failed -> throw ScriptFailure(result.reason, interpreter.providedCallPosition)
    }

    private companion object {
        const val DOUBLE = "Double"
        const val INT = "Int"
        const val LONG = "Long"

        /** The functions of plain numbers Kotlin has as `kotlin.math` functions of `Double`s. */
        val PLAIN = listOf(
            MathFunction.SQRT, MathFunction.CBRT, MathFunction.SIN, MathFunction.COS, MathFunction.TAN,
            MathFunction.SINH, MathFunction.COSH, MathFunction.TANH, MathFunction.ASINH, MathFunction.ACOSH, MathFunction.ATANH,
            MathFunction.EXP, MathFunction.LN, MathFunction.LOG10, MathFunction.LOG2, MathFunction.LOG,
            MathFunction.ABS, MathFunction.SIGN, MathFunction.FLOOR, MathFunction.CEIL, MathFunction.ROUND, MathFunction.TRUNCATE,
            MathFunction.MIN, MathFunction.MAX, MathFunction.HYPOT,
        )
    }
}
