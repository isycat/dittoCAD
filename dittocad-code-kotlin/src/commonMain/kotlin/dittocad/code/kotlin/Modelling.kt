package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionParameter
import com.sunnychung.lib.multiplatform.kotlite.model.DelegatedValue
import com.sunnychung.lib.multiplatform.kotlite.model.DoubleValue
import com.sunnychung.lib.multiplatform.kotlite.model.ExtensionProperty
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionModifier
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import com.sunnychung.lib.multiplatform.kotlite.model.IntValue
import com.sunnychung.lib.multiplatform.kotlite.model.KotlinValueHolder
import com.sunnychung.lib.multiplatform.kotlite.model.LibraryModule
import com.sunnychung.lib.multiplatform.kotlite.model.LongValue
import com.sunnychung.lib.multiplatform.kotlite.model.NumberValue
import com.sunnychung.lib.multiplatform.kotlite.model.ProvidedClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.model.StringValue
import com.sunnychung.lib.multiplatform.kotlite.model.UnitValue
import dittocad.code.Axis
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Declarations
import dittocad.code.DeclaredBody
import dittocad.code.DeclaredInput
import dittocad.code.DeclaredParameter
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.FaceNormal
import dittocad.code.FaceValue
import dittocad.code.MathFunction
import dittocad.code.Operator
import dittocad.code.ParameterRole
import dittocad.code.Plane
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.apply
import dittocad.code.quantity
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit

/** A length, an angle, an area or a volume in a script: the expression that defines it, exactly, and its value now. */
internal data class Measure(val expression: Expression, val quantity: Quantity)

/** The face input [name] with where its face lies: its coordinates read as `name.x`, resolved each evaluation. */
internal data class BoundFace(val name: String, val value: FaceValue)

/** The sketch input [name], as a script holds it to extrude its regions. */
internal data class SketchInput(val name: String)

/** The line [line] of the sketch bound to [sketch], by its id in the sketch, as a script holds it to turn about. */
internal data class SketchLine(val sketch: String, val line: String)

/** The unit normal of the face input it came from, [name] naming it for exactness: `wall.normal`. */
internal data class BoundDirection(val name: String, val value: FaceNormal)

/** Why a script's use of the modelling API cannot go on, and where the call is written. */
internal class ScriptFailure(val reason: String, val position: SourcePosition) : RuntimeException(reason)

/**
 * The kinds of value the modelling API gives scripts, as the interpreter names their classes; a measure's with the
 * [dimension] it has.
 */
internal enum class ScriptType(val written: String, val dimension: Dimension? = null) {
    LENGTH("Length", Dimension.LENGTH),
    ANGLE("Angle", Dimension.ANGLE),

    /**
     * A volume of the model: what `box(...)`, a Boolean or a move gives, and what `val block by volume(...)` declares;
     * one type, so what a script holds is a `Volume` however it was made (regression case 277).
     */
    SOLID("Volume"),

    /** What `param(20.mm)` gives: a length parameter to declare by delegation, `val size by param(20.mm)`. */
    LENGTH_PARAMETER("LengthParameter"),
    ANGLE_PARAMETER("AngleParameter"),

    /** A length times a length, `width * depth`; its square root is a length again. */
    AREA("Area", Dimension.AREA),

    /** A cubic measure, an area times a length; its cube root is a length again. Not a volume of the model: that is a [SOLID]. */
    VOLUME("VolumeMeasure", Dimension.VOLUME),

    /** An outline on the XY plane to revolve: `rectangle(10.mm, 30.mm).at(10.mm, 0.mm)`. */
    PROFILE("Profile"),

    /** One of the model's axes, `X`, `Y` or `Z`, to pattern along or round. */
    AXIS("Axis"),

    /** One of the model's principal planes, `XY`, `XZ` or `YZ`, to mirror in or cut with; `-XY` faces the other way. */
    PLANE("Plane"),

    /** How a pattern places each copy from the last: `along(X, 15.mm)`, `around(Z, 360.deg)`. */
    PLACEMENT("Placement"),

    /** A face of the model a script reads, declared `val wall by face()` and bound in the inspector. */
    FACE("Face"),

    /** What `face()` gives: a face to declare by delegation, `val wall by face()`. */
    FACE_DECLARATION("FaceDeclaration"),

    /** The unit normal of a face a script reads, `wall.normal`; its `x`, `y` and `z` are plain numbers. */
    DIRECTION("Direction"),

    /** A sketch of the model a script extrudes, declared `val outline by sketch()` and bound to a sketch outside it. */
    SKETCH("Sketch"),

    /** What `sketch()` gives: a sketch to declare by delegation, `val outline by sketch()`. */
    SKETCH_DECLARATION("SketchDeclaration"),

    /** A line of a sketch a script reads, by its id in the sketch, to turn the sketch's regions about: `outline.line("c3")`. */
    SKETCH_LINE("SketchLine"),
    ;

    val clazz = ProvidedClassDefinition(
        position = API_POSITION,
        fullQualifiedName = written,
        typeParameters = emptyList(),
        isInstanceCreationAllowed = false,
        primaryConstructorParameters = emptyList(),
        constructInstance = { _, _, position -> throw ScriptFailure("a $written is made by the modelling API, not constructed", position) },
    )

    companion object {
        /** The measure of [dimension], or null for a dimension scripts have no type for. */
        fun of(dimension: Dimension): ScriptType? = entries.firstOrNull { it.dimension == dimension }

        /** The measures, whose arithmetic is the same: lengths, angles, areas and volumes. */
        val measures: List<ScriptType> get() = entries.filter { it.dimension != null }
    }
}

/**
 * One run of one script: what it has declared so far, and the role each literal plays where the modelling API met it.
 * The state lives only while the script runs; [result] is what the run leaves. The script runs on a tree compiled
 * from a text of the same shape as [source]; [at] takes an offset in that text to the same place in [source].
 */
internal class ScriptRun(
    private val source: ScriptSource,
    private val model: Map<String, Quantity>,
    private val at: (Int) -> Int = { it },
    private val faces: Map<String, FaceValue> = emptyMap(),
) {
    private val parameters = ArrayList<DeclaredParameter>()
    private val bodies = ArrayList<DeclaredBody>()
    private val inputs = ArrayList<DeclaredInput>()
    private val sketches = ArrayList<DeclaredInput>()
    private val roles = HashMap<ControlId, String>()

    /**
     * What the run leaves, [last] the value of the script's last statement: a script that declares no volume and ends
     * with one, as `volume(cylinder(5.mm, 10.mm))` or `box(10.mm, 10.mm, 10.mm)`, makes that volume, its value as a
     * lambda's is its last expression (report 605).
     */
    fun result(last: RuntimeValue? = null) = Script(
        Declarations(withRolesByName(parameters), bodies.toList() + implicit(last), inputs.toList(), sketches.toList()),
        source.controls.map { control -> roles[control.id]?.let { control.copy(label = "${control.label} $it") } ?: control },
    )

    private fun implicit(last: RuntimeValue?): List<DeclaredBody> =
        (last as? KotlinValueHolder<*>)?.value.let { it as? Solid }?.takeIf { bodies.isEmpty() }?.let { solid ->
            val written = source.text.trimEnd()
            val start = written.lastIndexOf('\n') + 1
            listOf(DeclaredBody(IMPLICIT_VOLUME, named(solid, IMPLICIT_VOLUME), Span(start, written.length)))
        }.orEmpty()

    /** The model parameter [name], as the script reads it. */
    fun modelValue(name: String): Measure = Measure(Expression.Name(name), model.getValue(name))

    /**
     * [declared] with each parameter that no declaration gave a role taking the one its name says (`width`), unless a
     * parameter is declared with that role: a declaration wins over a name.
     */
    private fun withRolesByName(declared: List<DeclaredParameter>): List<DeclaredParameter> {
        val claimed = declared.mapNotNull { it.role }.toSet()
        return declared.map { parameter ->
            if (parameter.role != null) return@map parameter
            val byName = ParameterRole.entries.firstOrNull { it.named == parameter.name && it !in claimed }
            byName?.let { parameter.copy(role = it) } ?: parameter
        }
    }

    /**
     * [subject] with [unit]: exact for a literal, a whole number or a number a function defines (`sqrt(2.0).mm` is
     * `sqrt(2.0) * 1.mm`), refused for a number the script computed in binary.
     */
    fun measure(subject: RuntimeValue, unit: Unit, interpreter: Interpreter): Measure {
        val (expression, value) = number(subject, interpreter)
        val operand = (expression as? Expression.Negation)?.operand ?: expression
        val measured = when {
            operand is Expression.Literal && operand.unit == null ->
                operand.copy(unit = unit).let { if (expression is Expression.Negation) Expression.Negation(it) else it }
            else -> Expression.Binary(Operator.TIMES, expression, Expression.Literal(Decimal.of(1), unit))
        }
        return Measure(measured, Quantity.of(value, unit))
    }

    /** A plain number as an exact expression and its value; a number the script computed in binary is refused. */
    fun number(subject: RuntimeValue, interpreter: Interpreter): Pair<Expression, Double> {
        val value = (subject as? NumberValue<*>)?.value?.toDouble()
            ?: throw ScriptFailure("expected a number", interpreter.providedCallPosition)
        val exact = exactly(subject) ?: throw ScriptFailure(
            "this number is binary floating point, computed by the script, so it cannot reach the model exactly; " +
                "write it as a literal, or compute with lengths, angles and the maths functions",
            interpreter.providedCallPosition,
        )
        return exact to value
    }

    /**
     * What a plain number is exactly: a literal as written, a whole number, or what a maths function defines it as;
     * null for a number the script computed in binary floating point, or for what is not a number.
     */
    fun exactly(subject: RuntimeValue): Expression? = when (subject) {
        is IntValue -> written(subject.literal, subject.value.toDouble(), isWhole = true)
        is LongValue -> written(subject.literal, subject.value.toDouble(), isWhole = true)
        is DoubleValue -> subject.definition as? Expression ?: written(subject.literal, subject.value, isWhole = false)
        else -> null
    }

    /**
     * The literal written at [literal] with its sign, or else a whole number as its digits: null for a binary double.
     * A whole literal written outside the script, as an argument's default, is its digits too.
     */
    private fun written(literal: SourcePosition?, value: Double, isWhole: Boolean): Expression? {
        val control = literal?.let { source.controlAt(at(it.index)) }
        val unsigned = when {
            // A number's control holds a number.
            control != null -> Expression.Literal((control.value as ControlValue.Number).number, control = control.id)
            isWhole || (
                literal != null && value == kotlin.math.floor(
                    value,
                )
                ) -> Expression.Literal(Decimal.of(kotlin.math.abs(value.toLong())))
            else -> null
        }
        return unsigned?.let { if (value < 0) Expression.Negation(it) else it }
    }

    /** Notes that the literal behind [measure], if it is one written directly (with its sign), sets [role]. */
    fun role(measure: Measure, role: String) {
        val literal = (measure.expression as? Expression.Negation)?.operand ?: measure.expression
        ((literal as? Expression.Literal)?.control)?.let { roles.getOrPut(it) { role } }
    }

    fun declareParameter(name: String, value: Measure, interpreter: Interpreter, role: ParameterRole? = null): Measure {
        checkName(name, interpreter)
        if (name in model) throw ScriptFailure("'$name' is already a model parameter", interpreter.providedCallPosition)
        val span = source.parameterDeclaration(name)?.span ?: source.spanAt(at(interpreter.providedCallPosition.index))
        parameters += DeclaredParameter(name, value.expression, span, role)
        return Measure(Expression.Name(name), value.quantity)
    }

    /** Declares the face input [name] and gives where its face lies, bound outside the script. */
    fun declareInput(name: String, interpreter: Interpreter): BoundFace {
        checkName(name, interpreter)
        if (inputs.any { it.name == name }) throw ScriptFailure("'$name' is declared twice", interpreter.providedCallPosition)
        inputs += DeclaredInput(name, source.spanAt(at(interpreter.providedCallPosition.index)))
        val value = faces[name] ?: throw ScriptFailure(
            "no face is picked for '$name': pick one on the model in the inspector",
            interpreter.providedCallPosition,
        )
        return BoundFace(name, value)
    }

    /**
     * Declares the sketch input [name], bound outside the script: what the script extrudes of it is found where the
     * sketch lies each time the model is made, so the script runs without it.
     */
    fun declareSketch(name: String, interpreter: Interpreter): SketchInput {
        checkName(name, interpreter)
        if (inputs.any { it.name == name } || sketches.any { it.name == name }) {
            throw ScriptFailure("'$name' is declared twice", interpreter.providedCallPosition)
        }
        val span = source.declaration(Declarer.SKETCH, name)?.span ?: source.spanAt(at(interpreter.providedCallPosition.index))
        sketches += DeclaredInput(name, span)
        return SketchInput(name)
    }

    fun declareBody(name: String, solid: Solid, interpreter: Interpreter) {
        checkName(name, interpreter)
        val span = source.declaration(Declarer.VOLUME, name)?.span ?: source.spanAt(at(interpreter.providedCallPosition.index))
        bodies += DeclaredBody(name, named(solid, name), span)
    }

    private fun checkName(name: String, interpreter: Interpreter) {
        if (!IDENTIFIER.matches(name)) {
            throw ScriptFailure("'$name' is not a name: use letters, digits and _, from a letter on", interpreter.providedCallPosition)
        }
        if (parameters.any { it.name == name } || bodies.any { it.name == name }) {
            throw ScriptFailure("'$name' is declared twice", interpreter.providedCallPosition)
        }
    }

    /** [solid] with its primitives named in order under the body that declares them, as `block.box0`. */
    private fun named(solid: Solid, body: String): Solid = renamed(solid, body, 0).first

    private companion object {
        val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9_]*")

        /** The name of the volume a script's last expression makes, where it declares none. */
        const val IMPLICIT_VOLUME = "volume"
    }
}

/** [solid] with its primitives named `<body>.<kind><n>` from [first] on, and the next free number. */
private fun renamed(solid: Solid, body: String, first: Int): Pair<Solid, Int> = when (solid) {
    is Solid.Extrusion -> solid.copy(name = "$body.${primitiveKind(solid.profile)}$first") to first + 1
    is Solid.Revolution -> solid.copy(name = "$body.revolve$first") to first + 1
    is Solid.Sphere -> solid.copy(name = "$body.sphere$first") to first + 1
    is Solid.Gear -> solid.copy(name = "$body.gear$first") to first + 1
    is Solid.Moved -> renamed(solid.solid, body, first).let { (inner, next) -> solid.copy(solid = inner) to next }
    is Solid.Rotated -> renamed(solid.solid, body, first).let { (inner, next) -> solid.copy(solid = inner) to next }
    is Solid.Pattern -> renamed(solid.solid, body, first).let { (inner, next) ->
        solid.copy(name = "$body.pattern$next", solid = inner) to
            next + 1
    }
    is Solid.Mirrored -> renamed(solid.solid, body, first).let { (inner, next) ->
        solid.copy(name = "$body.mirror$next", solid = inner) to
            next + 1
    }
    is Solid.CutByPlane -> renamed(solid.solid, body, first).let { (inner, next) ->
        solid.copy(name = "$body.cut$next", solid = inner) to next + 1
    }
    is Solid.Blended -> renamed(solid.solid, body, first).let { (inner, next) ->
        val kind = if (solid.rounding == Solid.Blended.Rounding.FILLET) "fillet" else "chamfer"
        solid.copy(name = "$body.$kind$next", solid = inner) to next + 1
    }
    is Solid.Shelled -> renamed(solid.solid, body, first).let { (inner, next) ->
        solid.copy(name = "$body.shell$next", solid = inner) to next + 1
    }
    is Solid.Drafted -> renamed(solid.solid, body, first).let { (inner, next) ->
        solid.copy(name = "$body.draft$next", solid = inner) to next + 1
    }
    is Solid.Union -> renamedAll(solid.solids, body, first).let { (all, next) -> Solid.Union(all) to next }
    is Solid.Intersection -> renamedAll(solid.solids, body, first).let { (all, next) -> Solid.Intersection(all) to next }
    is Solid.Subtraction -> renamedAll(listOf(solid.target) + solid.tools, body, first).let { (all, next) ->
        Solid.Subtraction(all.first(), all.drop(1)) to next
    }
}

private fun renamedAll(solids: List<Solid>, body: String, first: Int): Pair<List<Solid>, Int> =
    solids.fold(emptyList<Solid>() to first) { (done, next), solid ->
        renamed(solid, body, next).let { (named, after) ->
            done + named to
                after
        }
    }

/** The kind a primitive's faces are named after: `box` for a rectangle swept, `cylinder` for a circle. */
internal fun primitiveKind(profile: Profile): String = when (profile) {
    is Profile.Rectangle -> "box"
    is Profile.Circle -> "cylinder"
    is Profile.Polygon -> "prism"
    is Profile.Sketched, is Profile.Faced -> "extrude"
}

/** Where the run under way is, for the modelling API of a script compiled once and run many times. */
internal class RunSlot {
    var current: ScriptRun? = null

    val run: ScriptRun get() = checkNotNull(current) { "the modelling API is called outside a run" }
}

/**
 * What a model parameter is to a script that reads it: a length, an angle, an area or a volume, as the script's own
 * are; a plain number that is whole, an `Int`; any other plain number, a `Double` that is the parameter itself, so the
 * model reads it by name, exactly. A quantity of any other dimension (a length to the fourth) a script cannot read.
 */
internal enum class ModelKind(val written: String, val measure: ScriptType?) {
    LENGTH("Length", ScriptType.LENGTH),
    ANGLE("Angle", ScriptType.ANGLE),
    AREA("Area", ScriptType.AREA),
    VOLUME("VolumeMeasure", ScriptType.VOLUME),
    WHOLE("Int", null),
    DECIMAL("Double", null),
    ;

    companion object {
        /** The kind [value] is to a script, or null for one it cannot read. */
        fun of(value: Quantity): ModelKind? = when (value.dimension) {
            Dimension.NONE -> if (isWhole(value.value)) WHOLE else DECIMAL
            else -> entries.firstOrNull { it.measure?.dimension == value.dimension }
        }

        /** Whether [value] is a whole number an `Int` holds. */
        private fun isWhole(value: Double) = value == kotlin.math.floor(value) && kotlin.math.abs(value) <= Int.MAX_VALUE
    }
}

/**
 * The model's parameters a script reads, named in [model] with their kinds, as global properties of one compilation:
 * each reads its value from the run in [slot].
 */
internal fun modelParameters(slot: RunSlot, model: Map<String, ModelKind>): List<GlobalProperty> = model.map { (name, kind) ->
    GlobalProperty(API_POSITION, name, kind.written, isMutable = false, getter = { interpreter ->
        val value = slot.run.modelValue(name)
        when (kind) {
            ModelKind.WHOLE -> IntValue(value.quantity.value.toInt(), interpreter.symbolTable())
            ModelKind.DECIMAL -> DoubleValue(value.quantity.value, interpreter.symbolTable(), definition = value.expression)
            ModelKind.LENGTH, ModelKind.ANGLE, ModelKind.AREA, ModelKind.VOLUME -> wrap(checkNotNull(kind.measure), value, interpreter)
        }
    })
}

/**
 * The modelling API scripts call: units on numbers, lengths, angles, areas and volumes, solids, the declarations of a
 * model, and maths ([ScriptMaths]). One instance serves every compilation of a front end; it acts on the run in [slot].
 */
internal class ModellingModule(private val slot: RunSlot) : LibraryModule("dittoCAD") {
    private val run: ScriptRun get() = slot.run

    private val maths = ScriptMaths(slot)

    override val classes = ScriptType.entries.map { it.clazz }

    private val faceCoordinates: List<ExtensionProperty> = listOf("x", "y", "z").map { axis ->
        ExtensionProperty(declaredName = axis, receiver = ScriptType.FACE.written, type = ScriptType.LENGTH.written, getter = {
                interpreter,
                subject,
                _,
            ->
            val face = (subject as KotlinValueHolder<*>).value as BoundFace
            wrap(ScriptType.LENGTH, Measure(Expression.Name("${face.name}.$axis"), face.value.at(axis)), interpreter)
        })
    }

    /** `wall.area` and `wall.normal` of a face, and the normal's components, each exact under the face's name. */
    private val faceData: List<ExtensionProperty> = listOf(
        ExtensionProperty(declaredName = "area", receiver = ScriptType.FACE.written, type = ScriptType.AREA.written, getter = {
                interpreter,
                subject,
                _,
            ->
            val face = (subject as KotlinValueHolder<*>).value as BoundFace
            wrap(ScriptType.AREA, Measure(Expression.Name("${face.name}.area"), face.value.area), interpreter)
        }),
        ExtensionProperty(declaredName = "normal", receiver = ScriptType.FACE.written, type = ScriptType.DIRECTION.written, getter = {
                interpreter,
                subject,
                _,
            ->
            val face = (subject as KotlinValueHolder<*>).value as BoundFace
            val bound = BoundDirection("${face.name}.normal", face.value.normal)
            DelegatedValue(bound, ScriptType.DIRECTION.clazz, symbolTable = interpreter.symbolTable())
        }),
    ) + listOf("x", "y", "z").map { axis ->
        ExtensionProperty(declaredName = axis, receiver = ScriptType.DIRECTION.written, type = "Double", getter = {
                interpreter,
                subject,
                _,
            ->
            val direction = (subject as KotlinValueHolder<*>).value as BoundDirection
            DoubleValue(direction.value.at(axis), interpreter.symbolTable(), definition = Expression.Name("${direction.name}.$axis"))
        })
    }

    override val properties: List<ExtensionProperty> = Unit.entries.flatMap { unit ->
        NUMBER_TYPES.map { receiver ->
            val type = checkNotNull(ScriptType.of(unit.dimension)) { "${unit.symbol} measures neither a length nor an angle" }
            ExtensionProperty(declaredName = unit.kotlinName, receiver = receiver, type = type.written, getter = {
                    interpreter,
                    subject,
                    _,
                ->
                wrap(type, run.measure(subject, unit, interpreter), interpreter)
            })
        }
    } + faceCoordinates + faceData

    override val globalProperties: List<GlobalProperty> = maths.constants +
        Axis.entries.map { axis ->
            GlobalProperty(API_POSITION, axis.name, ScriptType.AXIS.written, isMutable = false, getter = { interpreter ->
                DelegatedValue(axis, ScriptType.AXIS.clazz, symbolTable = interpreter.symbolTable())
            })
        } +
        Plane.entries.map { plane ->
            GlobalProperty(API_POSITION, plane.name, ScriptType.PLANE.written, isMutable = false, getter = { interpreter ->
                DelegatedValue(Facing(plane), ScriptType.PLANE.clazz, symbolTable = interpreter.symbolTable())
            })
        }

    override val functions: List<CustomFunctionDefinition> =
        arithmetic() + products() + solids() + profiles() + repeats() + gears() + declarations() + maths.functions

    private fun arithmetic(): List<CustomFunctionDefinition> = ScriptType.measures.flatMap { type ->
        val t = type.written
        listOf(
            operator(t, "plus", t, t) { i, a, args -> wrap(type, combine(Operator.PLUS, measure(a), measure(args[0]), i), i) },
            operator(t, "minus", t, t) { i, a, args -> wrap(type, combine(Operator.MINUS, measure(a), measure(args[0]), i), i) },
            operator(t, "unaryMinus", t) { i, a, _ ->
                wrap(type, measure(a).let { Measure(Expression.Negation(it.expression), -it.quantity) }, i)
            },
            operator(t, "compareTo", "Int", t) { i, a, args ->
                IntValue(measure(a).quantity.value.compareTo(measure(args[0]).quantity.value), i.symbolTable())
            },
        ) + NUMBER_TYPES.flatMap { number ->
            listOf(
                operator(t, "times", t, number) { i, a, args -> wrap(type, scaled(Operator.TIMES, measure(a), args[0], i), i) },
                operator(t, "div", t, number) { i, a, args -> wrap(type, scaled(Operator.DIVIDE, measure(a), args[0], i), i) },
                operator(number, "times", t, t) { i, a, args ->
                    wrap(type, scaled(Operator.TIMES, measure(args[0]), a, i, numberFirst = true), i)
                },
            )
        } + listOf(MathFunction.MIN, MathFunction.MAX).map { function ->
            global(function.written, t, listOf("a" to t, "b" to t)) { i, args -> wrap(type, call(function, args.map(::measure), i), i) }
        } +
            global(MathFunction.ABS.written, t, listOf("value" to t)) { i, args ->
                wrap(type, call(MathFunction.ABS, args.map(::measure), i), i)
            }
    }

    /**
     * Measures times and over each other, as far as scripts have types for: a length times a length is an area, an
     * area times a length a volume, and back by dividing.
     */
    private fun products(): List<CustomFunctionDefinition> {
        val (length, area, volume) = listOf(ScriptType.LENGTH, ScriptType.AREA, ScriptType.VOLUME)
        return listOf(
            Product(length, Operator.TIMES, length, area),
            Product(length, Operator.TIMES, area, volume),
            Product(area, Operator.TIMES, length, volume),
            Product(area, Operator.DIVIDE, length, length),
            Product(volume, Operator.DIVIDE, length, area),
            Product(volume, Operator.DIVIDE, area, length),
        ).map { (left, operator, right, result) ->
            val name = if (operator == Operator.TIMES) "times" else "div"
            operator(left.written, name, result.written, right.written) { i, a, args ->
                wrap(result, combine(operator, measure(a), measure(args[0]), i), i)
            }
        }
    }

    private data class Product(val left: ScriptType, val operator: Operator, val right: ScriptType, val result: ScriptType)

    /** [args] read as lengths, each noting the role its literal plays, `<kind>.<role>`. */
    private fun lengths(args: List<RuntimeValue>, kind: String, vararg roles: String) = args.zip(roles).map { (arg, role) ->
        measure(arg).also { run.role(it, "$kind.$role") }
    }

    private fun solids(): List<CustomFunctionDefinition> {
        val (l, a, s) = ScriptType.entries.map { it.written }
        return listOf(
            global("box", s, listOf("width" to l, "depth" to l, "height" to l)) { i, args ->
                val (width, depth, height) = lengths(args, "box", "width", "depth", "height")
                solid(Solid.Extrusion("", Profile.Rectangle(width.expression, depth.expression), height.expression), i)
            },
            global("cylinder", s, listOf("radius" to l, "height" to l)) { i, args ->
                val (radius, height) = lengths(args, "cylinder", "radius", "height")
                solid(Solid.Extrusion("", Profile.Circle(radius.expression), height.expression), i)
            },
            global("sphere", s, listOf("radius" to l)) { i, args ->
                val (radius) = lengths(args, "sphere", "radius")
                solid(Solid.Sphere("", radius.expression), i)
            },
            member(s, "move", s, listOf("x" to l, "y" to l, "z" to l)) { i, subject, args ->
                val (x, y, z) = lengths(args, "move", "x", "y", "z")
                solid(Solid.Moved(solidOf(subject), Point(x.expression, y.expression, z.expression)), i)
            },
            member(s, "on", s, listOf("plane" to ScriptType.PLANE.written)) { i, subject, args ->
                val facing = facingOf(args[0])
                val drawn = (solidOf(subject) as? Solid.Extrusion)
                    ?.takeIf { it.plane == Plane.XY && !facing.flipped && it.profile !is Profile.Sketched }
                    ?: throw ScriptFailure("on draws a box or a cylinder as made on XY, XZ or YZ", i.providedCallPosition)
                solid(drawn.copy(plane = facing.plane), i)
            },
            member(s, "rotateZ", s, listOf("angle" to a)) { i, subject, args ->
                solid(Solid.Rotated(solidOf(subject), Axis.Z, measure(args[0]).also { run.role(it, "rotateZ.angle") }.expression), i)
            },
            operator(s, "plus", s, s) { i, subject, args -> solid(Solid.Union(listOf(solidOf(subject), solidOf(args[0]))), i) },
            operator(s, "minus", s, s) { i, subject, args -> solid(Solid.Subtraction(solidOf(subject), listOf(solidOf(args[0]))), i) },
            global("revolve", s, listOf("profile" to ScriptType.PROFILE.written, "angle" to a)) { i, args ->
                val outline = outlineOf(args[0])
                val angle = measure(args[1]).also { run.role(it, "revolve.angle") }
                solid(Solid.Revolution("", outline.profile, outline.x, outline.y, angle.expression), i)
            },
            global("union", s, listOf("solids" to s), vararg = true) { i, args -> solid(Solid.Union(solids(args[0], i)), i) },
            global("union", s, listOf("solids" to "List<$s>")) { i, args -> solid(Solid.Union(solids(args[0], i)), i) },
            global("intersect", s, listOf("solids" to s), vararg = true) { i, args -> solid(Solid.Intersection(solids(args[0], i)), i) },
            member(s, "cut", s, listOf("tools" to s), vararg = true) { i, subject, args ->
                solid(Solid.Subtraction(solidOf(subject), solids(args[0], i)), i)
            },
            global("cut", s, listOf("target" to s, "tools" to s), vararg = true) { i, args ->
                solid(Solid.Subtraction(solidOf(args[0]), solids(args[1], i)), i)
            },
        )
    }

    /** The profiles a script draws, and the prism swept from a polygon. */
    private fun profiles(): List<CustomFunctionDefinition> {
        val (l, a, s) = ScriptType.entries.map { it.written }
        return listOf(
            // A prism's walls, after its angle, each how far that wall stands out from a regular prism's: none while regular.
            global(
                "prism",
                s,
                listOf("radius" to l, "sides" to "Int", "height" to l, "angle" to a, "walls" to l),
                vararg = true,
                defaults = NO_TURN,
            ) {
                    i,
                    args,
                ->
                val (radius) = lengths(args, "prism", "radius")
                // Its sides and its angle are read as a polygon's; its height as a length, after its sides.
                val (_, sides, tall, angle) = args
                val height = measure(tall).also { run.role(it, "prism.height") }
                val polygon = polygonOf("prism", radius.expression, sides, angle, i).copy(walls = walls(args.last()))
                solid(Solid.Extrusion("", polygon, height.expression), i)
            },
            global("rectangle", ScriptType.PROFILE.written, listOf("width" to l, "height" to l)) { i, args ->
                val (width, height) = lengths(args, "rectangle", "width", "height")
                profile(Outline(Profile.Rectangle(width.expression, height.expression)), i)
            },
            global("circle", ScriptType.PROFILE.written, listOf("radius" to l)) { i, args ->
                val (radius) = lengths(args, "circle", "radius")
                profile(Outline(Profile.Circle(radius.expression)), i)
            },
            global(
                "polygon",
                ScriptType.PROFILE.written,
                listOf("radius" to l, "sides" to "Int", "angle" to a, "walls" to l),
                vararg = true,
                defaults = NO_TURN,
            ) { i, args ->
                val (radius) = lengths(args, "polygon", "radius")
                profile(Outline(polygonOf("polygon", radius.expression, args[1], args[2], i).copy(walls = walls(args.last()))), i)
            },
            member(ScriptType.PROFILE.written, "at", ScriptType.PROFILE.written, listOf("x" to l, "y" to l)) { i, subject, args ->
                val (x, y) = lengths(args, "at", "x", "y")
                profile(outlineOf(subject).copy(x = x.expression, y = y.expression), i)
            },
        )
    }

    /** The kernel's operations on a solid a script made: its edges blended, the solid hollowed, its faces tilted. */
    private fun kernelOperations(): List<CustomFunctionDefinition> {
        val (l, a, s) = ScriptType.entries.map { it.written }
        return listOf(
            member(s, "fillet", s, listOf("radius" to l, "around" to "String"), vararg = true) { i, subject, args ->
                blended(Solid.Blended.Rounding.FILLET, subject, args, i)
            },
            member(s, "chamfer", s, listOf("distance" to l, "around" to "String"), vararg = true) { i, subject, args ->
                blended(Solid.Blended.Rounding.CHAMFER, subject, args, i)
            },
            member(s, "shell", s, listOf("thickness" to l, "open" to "String"), vararg = true) { i, subject, args ->
                val thickness = measure(args[0]).also { run.role(it, "shell.thickness") }
                solid(Solid.Shelled("", solidOf(subject), thickness.expression, picks(args[1])), i)
            },
            member(s, "draft", s, listOf("angle" to a, "faces" to "String"), vararg = true) { i, subject, args ->
                val angle = measure(args[0]).also { run.role(it, "draft.angle") }
                val faces = picks(args[1])
                if (faces.isEmpty()) throw ScriptFailure("draft names no face: name the faces to tilt", i.providedCallPosition)
                solid(Solid.Drafted("", solidOf(subject), angle.expression, faces), i)
            },
        )
    }

    /** The edges of a solid rounded or bevelled, `block.fillet(2.mm, "top")`: round the named faces, or every edge. */
    private fun blended(rounding: Solid.Blended.Rounding, subject: RuntimeValue, args: List<RuntimeValue>, i: Interpreter): RuntimeValue {
        val size = measure(args[0]).also { run.role(it, "${rounding.word}.${rounding.sizeWord}") }
        return solid(Solid.Blended("", solidOf(subject), rounding, size.expression, picks(args[1])), i)
    }

    /** The faces a call picks by name, its trailing `vararg` strings. */
    private fun picks(list: RuntimeValue): List<String> =
        ((list as KotlinValueHolder<*>).value as List<*>).map { (it as StringValue).value }

    private fun alongPath(): CustomFunctionDefinition = global(
        "path",
        ScriptType.PLACEMENT.written,
        listOf("sketch" to ScriptType.SKETCH.written, "curves" to "String"),
        vararg = true,
    ) { i, args ->
        val input = (args[0] as KotlinValueHolder<*>).value as SketchInput
        placement(Solid.Pattern.Step.Path(input.name, picks(args[1])), i)
    }

    /**
     * A solid and its copies, `solid.pattern(4, along(X, 15.mm))` or `pattern(6, around(Z, 360.deg).at(...))`, and a solid
     * reflected, `solid.mirror(YZ)` or `mirror(YZ, 20.mm)`.
     */
    private fun repeats(): List<CustomFunctionDefinition> {
        val (l, a, s) = ScriptType.entries.map { it.written }
        return listOf(
            member(s, "pattern", s, listOf("count" to "Int", "placement" to ScriptType.PLACEMENT.written)) { i, subject, args ->
                val (count, value) = run.number(args[0], i)
                if (!(value == kotlin.math.floor(value) && value >= 2.0 && value <= Solid.Pattern.MAX_COUNT)) {
                    throw ScriptFailure(
                        "a pattern holds 2 to ${Solid.Pattern.MAX_COUNT} with its source, not ${kotlinOf(count)}",
                        i.providedCallPosition,
                    )
                }
                run.role(Measure(count, Quantity.number(value)), "pattern.count")
                solid(Solid.Pattern("", solidOf(subject), count, placementOf(args[1])), i)
            },
            global("along", ScriptType.PLACEMENT.written, listOf("axis" to ScriptType.AXIS.written, "spacing" to l)) { i, args ->
                val spacing = measure(args[1]).also { run.role(it, "along.spacing") }
                placement(Solid.Pattern.Step.Along(axisOf(args[0]), spacing.expression), i)
            },
            alongPath(),
            global("around", ScriptType.PLACEMENT.written, listOf("axis" to ScriptType.AXIS.written, "angle" to a)) { i, args ->
                val angle = measure(args[1]).also { run.role(it, "around.angle") }
                placement(Solid.Pattern.Step.Around(axisOf(args[0]), angle.expression), i)
            },
            member(ScriptType.PLACEMENT.written, "at", ScriptType.PLACEMENT.written, listOf("x" to l, "y" to l, "z" to l)) {
                    i,
                    subject,
                    args,
                ->
                val around = placementOf(subject) as? Solid.Pattern.Step.Around
                    ?: throw ScriptFailure("a pattern along an axis has no centre to move: move the solid", i.providedCallPosition)
                val (x, y, z) = lengths(args, "at", "x", "y", "z")
                placement(around.copy(origin = Point(x.expression, y.expression, z.expression)), i)
            },
            operator(ScriptType.PLANE.written, "unaryMinus", ScriptType.PLANE.written) { i, subject, _ ->
                val facing = facingOf(subject)
                DelegatedValue(facing.copy(flipped = !facing.flipped), ScriptType.PLANE.clazz, symbolTable = i.symbolTable())
            },
            member(s, "cut", s, listOf("plane" to ScriptType.PLANE.written)) { i, subject, args -> cutByPlane(subject, args, i) },
            member(s, "cut", s, listOf("plane" to ScriptType.PLANE.written, "offset" to l)) { i, subject, args ->
                cutByPlane(subject, args, i)
            },
            global("cut", s, listOf("target" to s, "plane" to ScriptType.PLANE.written)) { i, args ->
                cutByPlane(args[0], args.drop(1), i)
            },
            global("cut", s, listOf("target" to s, "plane" to ScriptType.PLANE.written, "offset" to l)) { i, args ->
                cutByPlane(args[0], args.drop(1), i)
            },
            member(s, "mirror", s, listOf("plane" to ScriptType.PLANE.written)) { i, subject, args ->
                solid(Solid.Mirrored("", solidOf(subject), planeOf(args[0])), i)
            },
            member(s, "mirror", s, listOf("plane" to ScriptType.PLANE.written, "offset" to l)) { i, subject, args ->
                val offset = measure(args[1]).also { run.role(it, "mirror.offset") }
                solid(Solid.Mirrored("", solidOf(subject), planeOf(args[0]), offset.expression), i)
            },
        )
    }

    /**
     * Involute gears and racks, cut by the standard rack: `gear(2.mm, 20, 10.mm)`, a spur gear of 20 teeth of module 2,
     * 10 mm wide; `gear(2.mm, 20, 10.mm, helix = 20.deg, bore = 4.mm)`; `herringboneGear(2.mm, 20, 10.mm, 30.deg)`;
     * `internalGear(1.mm, 60, 8.mm, rim = 36.mm)`; `rack(2.mm, 12, 10.mm, back = 6.mm, helix = 20.deg)`; and
     * `herringboneInternalGear` and `herringboneRack` as `herringboneGear` is. The pressure angle is 20° unless given, the
     * helix, shift and backlash nothing. A straight bevel gear has its mate's tooth count and the angle between shafts,
     * as in bevelGear(2.mm, 24, 6.mm, 36, shaftAngle = 90.deg).
     */
    private fun gears(): List<CustomFunctionDefinition> {
        val (l, a, s) = ScriptType.entries.map { it.written }
        val teeth = listOf("module" to l, "teeth" to "Int", "width" to l)
        val pressure = "pressureAngle" to a
        val defaults = mapOf(
            "pressureAngle" to "20.deg",
            "shaftAngle" to "90.deg",
            "helix" to "0.deg",
            "bore" to "0.mm",
            "shift" to "0.0",
            "backlash" to "0.mm",
        )
        val bevel = listOf("mateTeeth" to "Int", "shaftAngle" to a, pressure, "bore" to l, "backlash" to l)
        val external = listOf(pressure, "helix" to a, "bore" to l, "shift" to "Double", "backlash" to l)
        val herringbone = listOf("helix" to a, pressure, "bore" to l, "shift" to "Double", "backlash" to l)
        val internal = listOf("rim" to l, pressure, "helix" to a, "shift" to "Double", "backlash" to l)
        val herringboneInternal = listOf("helix" to a, "rim" to l, pressure, "shift" to "Double", "backlash" to l)
        val rack = listOf("back" to l, pressure, "helix" to a, "backlash" to l)
        val herringboneRack = listOf("helix" to a, "back" to l, pressure, "backlash" to l)
        fun made(name: String, parameters: List<Pair<String, String>>, kind: Solid.Gear.GearKind, twice: Boolean) =
            global(name, s, teeth + parameters, defaults = defaults) { i, args ->
                gear(kind, twice, (teeth + parameters).map { it.first }.zip(args).toMap(), i)
            }
        fun drive(name: String, span: List<Pair<String, String>>): CustomFunctionDefinition {
            val thread = listOf("starts" to "Int", "lead" to l, "pitchRadius" to l)
            val parameters = thread + span + listOf(pressure, "backlash" to l)
            return global(name, s, parameters, defaults = defaults) { i, args ->
                gear(Solid.Gear.GearKind.EXTERNAL, herringbone = false, parameters.map { it.first }.zip(args).toMap(), i)
            }
        }
        return listOf(
            made("gear", external, Solid.Gear.GearKind.EXTERNAL, twice = false),
            made("bevelGear", bevel, Solid.Gear.GearKind.EXTERNAL, twice = false),
            made("herringboneGear", herringbone, Solid.Gear.GearKind.EXTERNAL, twice = true),
            made("internalGear", internal, Solid.Gear.GearKind.INTERNAL, twice = false),
            made("herringboneInternalGear", herringboneInternal, Solid.Gear.GearKind.INTERNAL, twice = true),
            made("rack", rack, Solid.Gear.GearKind.RACK, twice = false),
            made("herringboneRack", herringboneRack, Solid.Gear.GearKind.RACK, twice = true),
            drive("worm", listOf("length" to l)),
            drive("wormWheel", listOf("teeth" to "Int", "width" to l)),
        )
    }

    /** How far each wall of a polygon stands out from a regular one's, a call's trailing lengths, each noting its role. */
    private fun walls(list: RuntimeValue): List<Expression> = ((list as KotlinValueHolder<*>).value as List<*>).map {
        measure(it as RuntimeValue).also { m -> run.role(m, "walls.offset") }.expression
    }

    /** A regular polygon of the call [kind]'s [radius], its [sides] and the [angle] its first corner is turned by, each noting its role. */
    private fun polygonOf(kind: String, radius: Expression, sides: RuntimeValue, angle: RuntimeValue, i: Interpreter): Profile.Polygon {
        val count = run.number(sides, i).also { (exact, value) -> run.role(Measure(exact, Quantity.number(value)), "$kind.sides") }.first
        return Profile.Polygon(radius, count, measure(angle).also { run.role(it, "$kind.angle") }.expression)
    }

    /** A gear of [kind] from the call's [args] by name, each noting its role, `gear.<name>`; what a call does not take is nothing. */
    private fun gear(kind: Solid.Gear.GearKind, herringbone: Boolean, args: Map<String, RuntimeValue>, i: Interpreter): RuntimeValue {
        val given = GearArguments(args, i)
        return solid(
            Solid.Gear(
                "",
                kind,
                given.length("module"),
                given.number(if ("teeth" in args) "teeth" else "starts"),
                given.length(if ("length" in args) "length" else "width"),
                given.angle("pressureAngle"),
                given.helix(),
                herringbone,
                given.size(),
                given.number("shift"),
                given.length("backlash"),
                if ("mateTeeth" in args) Solid.Gear.Bevel(given.number("mateTeeth"), given.angle("shaftAngle")) else null,
                worm = given.worm(),
            ),
            i,
        )
    }

    private inner class GearArguments(private val args: Map<String, RuntimeValue>, private val i: Interpreter) {
        fun length(name: String) =
            args[name]?.let { measure(it).also { m -> run.role(m, "gear.$name") }.expression } ?: Expression.ZERO_LENGTH

        fun angle(name: String) = measure(args.getValue(name)).also { run.role(it, "gear.$name") }.expression

        fun number(name: String) = args[name]?.let { value ->
            run.number(value, i).also { (exact, value) -> run.role(Measure(exact, Quantity.number(value)), "gear.$name") }.first
        } ?: Expression.Literal(Decimal.of(0), null)

        fun size() = listOf("bore", "rim", "back").firstOrNull { it in args }?.let(::length) ?: Expression.ZERO_LENGTH

        fun helix() = if ("helix" in args) angle("helix") else Expression.Literal(Decimal.of(0), Unit.DEGREE)

        fun worm(): Solid.Gear.Worm? = if ("lead" in
            args
        ) {
            Solid.Gear.Worm(length("lead"), length("pitchRadius"), if ("teeth" in args) number("starts") else null)
        } else {
            null
        }
    }

    /**
     * `val size by param(20.mm)` declares the parameter `size`: `param` gives a parameter delegate, its
     * `provideDelegate` declares it under the property's name, and `getValue` reads it. `param("size", 20.mm)` declares
     * it by a name written out, as scripts did before kotl had delegated properties.
     */
    private fun declarations(): List<CustomFunctionDefinition> = listOf(
        ScriptType.LENGTH to ScriptType.LENGTH_PARAMETER,
        ScriptType.ANGLE to ScriptType.ANGLE_PARAMETER,
    ).flatMap { (type, parameter) ->
        val (t, p) = type.written to parameter.written
        listOf(
            global("param", t, listOf("name" to "String", "value" to t)) { i, args ->
                wrap(type, run.declareParameter((args[0] as StringValue).value, measure(args[1]), i), i)
            },
            global("param", p, listOf("value" to t)) { i, args -> parameterOf(parameter, Pending(measure(args[0]), role = null), i) },
            operator(p, "provideDelegate", p, "Any?", "KProperty<*>") { i, subject, args ->
                @Suppress("UNCHECKED_CAST")
                val name = (args[1] as KotlinValueHolder<String>).value
                val pending = pendingOf(subject)
                parameterOf(parameter, Pending(run.declareParameter(name, pending.measure, i, pending.role), pending.role), i)
            },
            operator(p, "getValue", t, "Any?", "KProperty<*>") { i, subject, _ -> wrap(type, pendingOf(subject).measure, i) },
        )
    } + Declarer.entries.mapNotNull { declarer -> declarer.role?.let { declarer.written to it } }.map { (written, role) ->
        // `val left by xParam(10.mm)`: a length parameter that is the script's x, y, z, width or height on the model.
        global(written, ScriptType.LENGTH_PARAMETER.written, listOf("value" to ScriptType.LENGTH.written)) { i, args ->
            parameterOf(ScriptType.LENGTH_PARAMETER, Pending(measure(args[0]), role), i)
        }
    } + kernelOperations() + faces() + sketches() + volumes()

    /**
     * `val wall by face()` declares the face input `wall`, bound to a face of the model outside the script, and reads
     * where it lies as `wall.x`, `wall.y` and `wall.z`.
     */
    private fun faces(): List<CustomFunctionDefinition> = listOf(
        global(Declarer.FACE.written, ScriptType.FACE_DECLARATION.written, emptyList()) { i, _ ->
            DelegatedValue(Unit, ScriptType.FACE_DECLARATION.clazz, symbolTable = i.symbolTable())
        },
        operator(ScriptType.FACE_DECLARATION.written, "provideDelegate", ScriptType.FACE.written, "Any?", "KProperty<*>") { i, _, args ->
            @Suppress("UNCHECKED_CAST")
            val name = (args[1] as KotlinValueHolder<String>).value
            DelegatedValue(run.declareInput(name, i), ScriptType.FACE.clazz, symbolTable = i.symbolTable())
        },
        operator(ScriptType.FACE.written, "getValue", ScriptType.FACE.written, "Any?", "KProperty<*>") { _, subject, _ ->
            checkNotNull(subject)
        },
    )

    /**
     * `val outline by sketch()` declares the sketch input `outline`, bound to a sketch of the model outside the script;
     * `extrude(outline, 10.mm)` sweeps its regions, or those named after the distance, where the sketch lies.
     */
    private fun sketches(): List<CustomFunctionDefinition> = sketchTypes().let { (sk, an, ax) -> sketchFunctions(sk, an, ax) }

    private fun sketchTypes() = Triple(ScriptType.SKETCH.written, ScriptType.ANGLE.written, ScriptType.AXIS.written)

    /**
     * The regions of the sketch [sketch] holds, or those [regions] names, turned [angle] about the sketch's own [axis],
     * X or Y through its origin: `revolve(outline, 360.deg)`, `revolve(outline, X, 90.deg, "r0")`.
     */
    private fun sketchRevolved(
        sketch: RuntimeValue,
        axis: Axis,
        angle: RuntimeValue,
        regions: RuntimeValue,
        i: Interpreter,
        line: SketchLine? = null,
    ): RuntimeValue {
        if (axis == Axis.Z) throw ScriptFailure("a sketch turns about its own X or Y axis, in its plane", i.providedCallPosition)
        val input = (sketch as KotlinValueHolder<*>).value as SketchInput
        if (line != null && line.sketch != input.name) {
            throw ScriptFailure(
                "the line is ${line.sketch}'s, not ${input.name}'s: turn a sketch about its own line",
                i.providedCallPosition,
            )
        }
        val turn = measure(angle).also { run.role(it, "revolve.angle") }
        val profile = Profile.Sketched(input.name, picks(regions).ifEmpty { null })
        val zero = Expression.ZERO_LENGTH
        return solid(Solid.Revolution("", profile, zero, zero, turn.expression, axis, line?.line), i)
    }

    @Suppress("LongMethod")
    private fun sketchFunctions(sk: String, an: String, ax: String): List<CustomFunctionDefinition> = listOf(
        member(sk, "line", ScriptType.SKETCH_LINE.written, listOf("id" to "String")) { i, subject, args ->
            val input = (subject as KotlinValueHolder<*>).value as SketchInput
            DelegatedValue(
                SketchLine(input.name, (args[0] as StringValue).value),
                ScriptType.SKETCH_LINE.clazz,
                symbolTable = i.symbolTable(),
            )
        },
        global(
            "revolve",
            ScriptType.SOLID.written,
            listOf("sketch" to sk, "line" to ScriptType.SKETCH_LINE.written, "angle" to an, "regions" to "String"),
            vararg = true,
        ) { i, args ->
            val (sketch, line, angle, regions) = args
            sketchRevolved(sketch, Axis.Y, angle, regions, i, (line as KotlinValueHolder<*>).value as SketchLine)
        },
        global("extrude", ScriptType.SOLID.written, listOf("face" to ScriptType.FACE.written, "distance" to ScriptType.LENGTH.written)) {
                i,
                args,
            ->
            val face = (args[0] as KotlinValueHolder<*>).value as BoundFace
            val distance = measure(args[1]).also { run.role(it, "extrude.distance") }
            solid(Solid.Extrusion("", Profile.Faced(face.name), distance.expression), i)
        },
        global(Declarer.SKETCH.written, ScriptType.SKETCH_DECLARATION.written, emptyList()) { i, _ ->
            DelegatedValue(Unit, ScriptType.SKETCH_DECLARATION.clazz, symbolTable = i.symbolTable())
        },
        operator(ScriptType.SKETCH_DECLARATION.written, "provideDelegate", ScriptType.SKETCH.written, "Any?", "KProperty<*>") {
                i,
                _,
                args,
            ->
            @Suppress("UNCHECKED_CAST")
            val name = (args[1] as KotlinValueHolder<String>).value
            DelegatedValue(run.declareSketch(name, i), ScriptType.SKETCH.clazz, symbolTable = i.symbolTable())
        },
        global(
            "extrude",
            ScriptType.SOLID.written,
            listOf(
                "sketch" to ScriptType.SKETCH.written,
                "distance" to ScriptType.LENGTH.written,
                "regions" to "String",
            ),
            vararg = true,
        ) {
                i,
                args,
            ->
            val input = (args[0] as KotlinValueHolder<*>).value as SketchInput
            val distance = measure(args[1]).also { run.role(it, "extrude.distance") }
            val regions = picks(args[2]).ifEmpty { null }
            solid(Solid.Extrusion("", Profile.Sketched(input.name, regions), distance.expression), i)
        },
        global("revolve", ScriptType.SOLID.written, listOf("sketch" to sk, "angle" to an, "regions" to "String"), vararg = true) {
                i,
                args,
            ->
            sketchRevolved(args[0], Axis.Y, args[1], args[2], i)
        },
        global(
            "revolve",
            ScriptType.SOLID.written,
            listOf("sketch" to sk, "axis" to ax, "angle" to an, "regions" to "String"),
            vararg = true,
        ) {
                i,
                args,
            ->
            val (sketch, axis, angle, regions) = args
            sketchRevolved(sketch, axisOf(axis), angle, regions, i)
        },
        operator(ScriptType.SKETCH.written, "getValue", ScriptType.SKETCH.written, "Any?", "KProperty<*>") { _, subject, _ ->
            checkNotNull(subject)
        },
    )

    /**
     * `val block by volume(box(...))` declares the volume `block`: `volume` gives the volume, and a volume delegated to
     * declares itself under the property's name, its `provideDelegate`, and reads as itself, its `getValue`. A volume
     * named as it is made, in a loop, is declared by its name written out: `volume("b$i", box(...))`.
     */
    private fun volumes(): List<CustomFunctionDefinition> {
        val s = ScriptType.SOLID.written
        return listOf(
            global(Declarer.VOLUME.written, "Unit", listOf("name" to "String", "solid" to s)) { i, args ->
                run.declareBody((args[0] as StringValue).value, solidOf(args[1]), i)
                UnitValue
            },
            global(Declarer.VOLUME.written, s, listOf("solid" to s)) { i, args -> solid(solidOf(args[0]), i) },
            operator(s, "provideDelegate", s, "Any?", "KProperty<*>") { i, subject, args ->
                @Suppress("UNCHECKED_CAST")
                run.declareBody((args[1] as KotlinValueHolder<String>).value, solidOf(subject), i)
                subject
            },
            operator(s, "getValue", s, "Any?", "KProperty<*>") { i, subject, _ -> solid(solidOf(subject), i) },
        )
    }

    /** [target] cut by the plane [args] name, and the offset they give it, if any: `cut(XY, 4.mm)`, `cut(-XY)`. */
    private fun cutByPlane(target: RuntimeValue, args: List<RuntimeValue>, interpreter: Interpreter): RuntimeValue {
        val facing = facingOf(args[0])
        val offset = args.getOrNull(1)?.let { measure(it).also { offset -> run.role(offset, "cut.offset") }.expression }
        val cut = Solid.CutByPlane("", solidOf(target), facing.plane, offset ?: Expression.ZERO_LENGTH, facing.flipped)
        return solid(cut, interpreter)
    }

    private fun combine(operator: Operator, a: Measure, b: Measure, interpreter: Interpreter) =
        Measure(Expression.Binary(operator, a.expression, b.expression), evaluated(operator.apply(a.quantity, b.quantity), interpreter))

    private fun scaled(
        operator: Operator,
        a: Measure,
        factor: RuntimeValue,
        interpreter: Interpreter,
        numberFirst: Boolean = false,
    ): Measure {
        val (expression, value) = run.number(factor, interpreter)
        val number = Quantity.number(value)
        return if (numberFirst) {
            Measure(Expression.Binary(operator, expression, a.expression), evaluated(operator.apply(number, a.quantity), interpreter))
        } else {
            Measure(Expression.Binary(operator, a.expression, expression), evaluated(operator.apply(a.quantity, number), interpreter))
        }
    }

    private fun call(function: MathFunction, arguments: List<Measure>, interpreter: Interpreter) = Measure(
        Expression.Call(function, arguments.map { it.expression }),
        evaluated(function.apply(arguments.map { it.quantity }), interpreter),
    )

    private fun evaluated(result: Evaluated, interpreter: Interpreter): Quantity = when (result) {
        is Evaluated.Value -> result.quantity
        is Evaluated.Failed -> throw ScriptFailure(result.reason, interpreter.providedCallPosition)
    }

    private fun solids(list: RuntimeValue, interpreter: Interpreter): List<Solid> {
        val items = (list as KotlinValueHolder<*>).value as List<*>
        if (items.isEmpty()) throw ScriptFailure("needs at least one solid", interpreter.providedCallPosition)
        return items.map { solidOf(it as RuntimeValue) }
    }
}

internal val API_POSITION = SourcePosition("dittoCAD", 1, 1)

internal val NUMBER_TYPES = listOf("Int", "Long", "Double")

internal fun wrap(type: ScriptType, measure: Measure, interpreter: Interpreter): RuntimeValue =
    DelegatedValue(measure, type.clazz, symbolTable = interpreter.symbolTable())

private fun solid(solid: Solid, interpreter: Interpreter): RuntimeValue =
    DelegatedValue(solid, ScriptType.SOLID.clazz, symbolTable = interpreter.symbolTable())

internal fun measure(value: RuntimeValue?): Measure = (value as KotlinValueHolder<*>).value as Measure

/** What a parameter delegate holds: the value it declares, and the role it declares it with, if any. */
private data class Pending(val measure: Measure, val role: ParameterRole?)

private fun parameterOf(type: ScriptType, pending: Pending, interpreter: Interpreter): RuntimeValue =
    DelegatedValue(pending, type.clazz, symbolTable = interpreter.symbolTable())

private fun pendingOf(value: RuntimeValue?): Pending = (value as KotlinValueHolder<*>).value as Pending

private fun solidOf(value: RuntimeValue?): Solid = (value as KotlinValueHolder<*>).value as Solid

/** A profile a script draws on the XY plane, its origin moved to ([x], [y]). */
private data class Outline(val profile: Profile, val x: Expression = Expression.ZERO_LENGTH, val y: Expression = Expression.ZERO_LENGTH)

private fun profile(outline: Outline, interpreter: Interpreter): RuntimeValue =
    DelegatedValue(outline, ScriptType.PROFILE.clazz, symbolTable = interpreter.symbolTable())

private fun outlineOf(value: RuntimeValue?): Outline = (value as KotlinValueHolder<*>).value as Outline

private fun placement(step: Solid.Pattern.Step, interpreter: Interpreter): RuntimeValue =
    DelegatedValue(step, ScriptType.PLACEMENT.clazz, symbolTable = interpreter.symbolTable())

private fun placementOf(value: RuntimeValue?): Solid.Pattern.Step = (value as KotlinValueHolder<*>).value as Solid.Pattern.Step

private fun axisOf(value: RuntimeValue?): Axis = (value as KotlinValueHolder<*>).value as Axis

/** A principal plane as a script names it: `XY`, or `-XY` facing the other way. */
private data class Facing(val plane: Plane, val flipped: Boolean = false)

private fun facingOf(value: RuntimeValue?): Facing = (value as KotlinValueHolder<*>).value as Facing

private fun planeOf(value: RuntimeValue?): Plane = facingOf(value).plane

internal fun definition(
    receiver: String?,
    name: String,
    returns: String,
    parameters: List<Pair<String, String>>,
    modifiers: Set<FunctionModifier> = emptySet(),
    vararg: Boolean = false,
    defaults: Map<String, String> = emptyMap(),
    run: (Interpreter, RuntimeValue?, List<RuntimeValue>) -> RuntimeValue,
) = CustomFunctionDefinition(
    position = API_POSITION,
    receiverType = receiver,
    functionName = name,
    returnType = returns,
    parameterTypes = parameters.mapIndexed { index, (parameter, type) ->
        CustomFunctionParameter(
            parameter,
            type,
            defaults[parameter],
            modifiers = if (vararg && index == parameters.lastIndex) setOf("vararg") else emptySet(),
        )
    },
    modifiers = modifiers,
    executable = { interpreter, subject, args, _ -> run(interpreter, subject, args) },
)

internal fun operator(
    receiver: String,
    name: String,
    returns: String,
    vararg parameters: String,
    run: (Interpreter, RuntimeValue, List<RuntimeValue>) -> RuntimeValue,
) = member(receiver, name, returns, parameters.mapIndexed { index, type -> "p$index" to type }, setOf(FunctionModifier.operator), run = run)

internal fun member(
    receiver: String,
    name: String,
    returns: String,
    parameters: List<Pair<String, String>>,
    modifiers: Set<FunctionModifier> = emptySet(),
    vararg: Boolean = false,
    run: (Interpreter, RuntimeValue, List<RuntimeValue>) -> RuntimeValue,
) = definition(receiver, name, returns, parameters, modifiers, vararg) { interpreter, subject, args ->
    run(interpreter, checkNotNull(subject) { "$receiver.$name is called on a value" }, args)
}

internal fun global(
    name: String,
    returns: String,
    parameters: List<Pair<String, String>>,
    vararg: Boolean = false,
    defaults: Map<String, String> = emptyMap(),
    run: (Interpreter, List<RuntimeValue>) -> RuntimeValue,
) = definition(null, name, returns, parameters, vararg = vararg, defaults = defaults) { interpreter, _, args -> run(interpreter, args) }

/** A polygon's first corner along its plane's first axis, unless an angle is given. */
private val NO_TURN = mapOf("angle" to "0.deg")
