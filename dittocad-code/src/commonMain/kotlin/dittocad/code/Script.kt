package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import kotlin.jvm.JvmInline

/**
 * What a script's parameter is on the model, so the window can drag it there (owner report 88): a position along an
 * axis, or a size. A parameter takes a role by how it is declared (`val left by xParam(10.mm)`), or else by its name
 * ([named]: `val width by param(40.mm)`), unless another parameter is declared with that role.
 */
enum class ParameterRole(val named: String) {
    X("x"),
    Y("y"),
    Z("z"),
    WIDTH("width"),
    HEIGHT("height"),
}

/**
 * A parameter a script adds to the model, defined by [value]; [span] is its declaration in the source, and [role] what
 * it is on the model, if it is one of those.
 */
data class DeclaredParameter(val name: String, val value: Expression, val span: Span, val role: ParameterRole? = null)

/** A body a script adds to the model, made by [solid]; [span] is its declaration in the source. */
data class DeclaredBody(val name: String, val solid: Solid, val span: Span)

/** A face a script reads, declared as `val wall by face()`; [span] is its declaration in the source. */
data class DeclaredInput(val name: String, val span: Span)

/**
 * What a face a script reads is when it runs: a point of its plane, each coordinate a length; its unit [normal],
 * pointing out of the body; and its [area].
 */
data class FaceValue(
    val x: Quantity,
    val y: Quantity,
    val z: Quantity,
    val normal: FaceNormal = FaceNormal(0.0, 0.0, 1.0),
    val area: Quantity = Quantity(0.0, Dimension.AREA),
) {
    /** The coordinate named [axis]: x, y or z. */
    fun at(axis: String): Quantity = when (axis) {
        "x" -> x
        "y" -> y
        "z" -> z
        else -> error("a face has no coordinate $axis")
    }
}

/** The unit normal of a face a script reads, pointing out of its body; each component a plain number. */
data class FaceNormal(val x: Double, val y: Double, val z: Double) {
    /** The component named [axis]: x, y or z. */
    fun at(axis: String): Double = when (axis) {
        "x" -> x
        "y" -> y
        "z" -> z
        else -> error("a normal has no component $axis")
    }
}

/** What a script declares, in source order: the model's own structures, as the window would make them. */
data class Declarations(
    val parameters: List<DeclaredParameter> = emptyList(),
    val bodies: List<DeclaredBody> = emptyList(),
    val inputs: List<DeclaredInput> = emptyList(),
)

/** A script's run: what it declares, and every literal of its source as a control. */
data class Script(val declarations: Declarations, val controls: List<Control>)

/** A control's identity within one source text. */
@JvmInline
value class ControlId(val value: String) {
    override fun toString(): String = value
}

/**
 * What a control is set to: a number with its unit ([Number]), or one entry of a choice by its name ([Entry]): `true`,
 * `false` or an enum's entry.
 */
sealed interface ControlValue {
    /** A signed number with an optional unit, as a control shows it and as a user types into it: `-2.5 mm`. */
    data class Number(val number: Decimal, val unit: Unit? = null, val negative: Boolean = false) : ControlValue {
        val dimension: Dimension get() = unit?.dimension ?: Dimension.NONE

        override fun toString(): String = (if (negative) "-" else "") + listOfNotNull(number.text, unit?.symbol).joinToString(" ")
    }

    /** One of a choice's entries by its name alone: `true`, or `ROUND` of an enum `Style`. */
    data class Entry(val name: String) : ControlValue {
        override fun toString(): String = name
    }

    companion object {
        /** The number [number] with [unit], negated where [negative]. */
        operator fun invoke(number: Decimal, unit: Unit? = null, negative: Boolean = false): Number = Number(number, unit, negative)

        /** The number [text] writes, as `25 mm` or `-3`; null when it writes anything but a signed number and a unit. */
        fun parse(text: String): Number? = when (val expression = parseMaths(text).valueOrNull()) {
            is Expression.Literal -> Number(expression.number, expression.unit)
            is Expression.Negation -> (expression.operand as? Expression.Literal)?.let { Number(it.number, it.unit, negative = true) }
            else -> null
        }
    }
}

/**
 * What a control holds, worked out once for each edit of the script: the type its `val` is written with, or else the
 * type of the value it is written as.
 */
sealed interface ControlType {
    /** A measure in units of [dimension]: a length, an angle. */
    data class Measure(val dimension: Dimension) : ControlType

    /** A whole number: an `Int` or a `Long`. */
    data object Whole : ControlType

    /** A number that may have a fraction: a `Double`. */
    data object DecimalNumber : ControlType

    /** `true` or `false`. */
    data object Truth : ControlType

    /** One of the [entries] of the enum [name], in the order it declares them; set, it is written `name.ENTRY`. */
    data class Choice(val name: String, val entries: List<String>) : ControlType

    companion object {
        /** The type a number written as [value] has where nothing says otherwise: by its unit, else by its fraction. */
        fun of(value: ControlValue.Number): ControlType = when {
            value.unit != null -> Measure(value.unit.dimension)
            value.number.text.any { it == '.' || it == 'e' || it == 'E' } -> DecimalNumber
            else -> Whole
        }
    }
}

/**
 * How a script offers one of its literals as a control. The window offers a [PARAMETER]'s control always, a [VALUE]'s when the user asks for them, and never
 * a [LITERAL]'s, which stays a control only so a drag on the model can rewrite it in place.
 */
enum class ControlOrigin {
    /** The value a parameter is declared with: `val size by param(40.mm)`. */
    PARAMETER,

    /** The whole value of a top-level `val`: `val gap = 2.mm`. A `var` is never one. */
    VALUE,

    /** Any other literal: an argument, part of an expression, a `var`'s value. */
    LITERAL,
}

/**
 * A literal of a script that the window can show and change: typing or dragging a value rewrites only its text, so the
 * script keeps its structure, names, comments and layout. [span] covers the literal with its sign and unit; [origin]
 * says how the script offers it, and [type] what it holds: a [ControlValue.Number] for a measure or a number, an
 * [ControlValue.Entry] for a truth or a choice.
 */
data class Control(
    val id: ControlId,
    val label: String,
    val value: ControlValue,
    val span: Span,
    val origin: ControlOrigin = ControlOrigin.LITERAL,
    val type: ControlType = ControlType.of(requireNotNull(value as? ControlValue.Number) { "a choice's control is given its type" }),
)

/** The sizes of a primitive a face can drag: a box's width, depth and height, a cylinder's radius and height. */
enum class Size { WIDTH, DEPTH, HEIGHT, RADIUS }

/**
 * The control that sets [size] of the primitive named [primitive] (the stem of its faces' names, as `block.box0`): the
 * literal written there, or the literal a parameter of the same script named there is declared as. Null when the size
 * is computed or a model parameter sets it.
 */
fun Script.controlDriving(primitive: String, size: Size): Control? {
    val extrusion = declarations.bodies.flatMap { it.solid.extrusions }.firstOrNull { it.name == primitive } ?: return null
    val expression = when (size) {
        Size.HEIGHT -> extrusion.distance
        Size.WIDTH -> (extrusion.profile as? Profile.Rectangle)?.width
        Size.DEPTH -> (extrusion.profile as? Profile.Rectangle)?.height
        Size.RADIUS -> (extrusion.profile as? Profile.Circle)?.radius
    }
    val literal = when (expression) {
        is Expression.Literal -> expression
        is Expression.Name -> declarations.parameters.firstOrNull { it.name == expression.name }?.value as? Expression.Literal
        else -> null
    }
    return literal?.control?.let { id -> controls.firstOrNull { it.id == id } }
}

/**
 * A language scripts are written in. A front end turns its source into the model's own structures and writes them back
 * as source, and helps edit it ([Assist]); evaluation, caching, identities and dual editing never depend on the language.
 */
interface Frontend : Assist {
    /**
     * Runs [source], which may read the model's [parameters] and the [faces] bound to the inputs it declares: what it
     * declares and its controls, or why it stopped.
     */
    fun run(source: String, parameters: Map<String, Quantity>, faces: Map<String, FaceValue> = emptyMap()): Checked<Script>

    /** The names [source] reads that it does not declare: the model parameters it depends on. Empty when it does not read. */
    fun readNames(source: String): Set<String>

    /** The face inputs [source] declares, in order, whether or not a face is bound to each yet: what the inspector offers to pick. */
    fun inputNames(source: String): List<String> = emptyList()

    /**
     * [source] with control [id] set to [value], written as typed: a number for a measure or a number, an entry for a
     * truth or a choice (written `Enum.ENTRY`); the rest of the text is unchanged.
     */
    fun withControl(source: String, id: ControlId, value: ControlValue): Checked<String>

    /** Source in this language that declares [declarations]. */
    fun write(declarations: Declarations): String
}
