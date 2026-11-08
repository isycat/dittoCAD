package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import kotlin.jvm.JvmInline

/** A parameter a script adds to the model, defined by [value]; [span] is its declaration in the source. */
data class DeclaredParameter(val name: String, val value: Expression, val span: Span)

/** A body a script adds to the model, made by [solid]; [span] is its declaration in the source. */
data class DeclaredBody(val name: String, val solid: Solid, val span: Span)

/** What a script declares, in source order: the model's own structures, as the window would make them. */
data class Declarations(val parameters: List<DeclaredParameter> = emptyList(), val bodies: List<DeclaredBody> = emptyList())

/** A script's run: what it declares, and every literal of its source as a control. */
data class Script(val declarations: Declarations, val controls: List<Control>)

/** A control's identity within one source text. */
@JvmInline
value class ControlId(val value: String) {
    override fun toString(): String = value
}

/** A signed number with an optional unit, as a control shows it and as a user types into it: `-2.5 mm`. */
data class ControlValue(val number: Decimal, val unit: Unit? = null, val negative: Boolean = false) {
    val dimension: Dimension get() = unit?.dimension ?: Dimension.NONE

    override fun toString(): String = (if (negative) "-" else "") + listOfNotNull(number.text, unit?.symbol).joinToString(" ")

    companion object {
        /** The value [text] writes, as `25 mm` or `-3`; null when it writes anything but a signed number and a unit. */
        fun parse(text: String): ControlValue? = when (val expression = parseMaths(text).valueOrNull()) {
            is Expression.Literal -> ControlValue(expression.number, expression.unit)
            is Expression.Negation -> (expression.operand as? Expression.Literal)?.let { ControlValue(it.number, it.unit, negative = true) }
            else -> null
        }
    }
}

/**
 * A literal of a script that the window can show and change: typing or dragging a value rewrites only its text, so the
 * script keeps its structure, names, comments and layout. [span] covers the literal with its sign and unit.
 */
data class Control(val id: ControlId, val label: String, val value: ControlValue, val span: Span)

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
 * as source; evaluation, caching, identities and dual editing never depend on the language.
 */
interface Frontend {
    /** Runs [source], which may read the model's [parameters]: what it declares and its controls, or why it stopped. */
    fun run(source: String, parameters: Map<String, Quantity>): Checked<Script>

    /** The names [source] reads that it does not declare: the model parameters it depends on. Empty when it does not read. */
    fun readNames(source: String): Set<String>

    /** [source] with control [id] set to [value], written as typed; the rest of the text is unchanged. */
    fun withControl(source: String, id: ControlId, value: ControlValue): Checked<String>

    /** Source in this language that declares [declarations]. */
    fun write(declarations: Declarations): String
}
