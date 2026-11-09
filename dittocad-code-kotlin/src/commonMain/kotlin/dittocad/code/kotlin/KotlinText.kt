package dittocad.code.kotlin

import dittocad.code.Axis
import dittocad.code.ControlValue
import dittocad.code.Declarations
import dittocad.code.DeclaredParameter
import dittocad.code.Expression
import dittocad.code.MathFunction
import dittocad.code.Plane
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.bindsLooser

/** A script that declares [declarations]: each parameter as a property delegated to `param`, then each volume. */
internal fun kotlinOf(declarations: Declarations): String =
    declarations.parameters.joinToString("") { "val ${it.name} by ${declarerOf(it).written}(${kotlinOf(it.value)})\n" } +
        declarations.bodies.joinToString("") { "${Declarer.VOLUME.written}(\"${it.name}\", ${kotlinOf(it.solid)})\n" }

/** The declarer a parameter is written with: its role's, unless its name already says the role. */
private fun declarerOf(parameter: DeclaredParameter): Declarer =
    parameter.role?.takeIf { it.named != parameter.name }?.let { role -> Declarer.entries.first { it.role == role } } ?: Declarer.PARAM

/** A number control's value as a script writes it: `25.mm`, `-3`. */
internal fun kotlinOf(value: ControlValue.Number): String =
    (if (value.negative) "-" else "") + value.number + value.unit?.let { ".${it.kotlinName}" }.orEmpty()

internal fun kotlinOf(expression: Expression): String = when (expression) {
    is Expression.Literal -> expression.number.text + expression.unit?.let { ".${it.kotlinName}" }.orEmpty()
    is Expression.Name -> expression.name
    is Expression.Negation ->
        "-" +
            expression.operand.let { if (it is Expression.Binary || it is Expression.Negation) "(${kotlinOf(it)})" else kotlinOf(it) }
    is Expression.Binary -> {
        val left = kotlinOf(expression.left).let { if (expression.left.bindsLooser(expression.operator, isRight = false)) "($it)" else it }
        val right = kotlinOf(expression.right).let {
            if (expression.right.bindsLooser(expression.operator, isRight = true)) "($it)" else it
        }
        "$left ${expression.operator.symbol} $right"
    }
    is Expression.Call -> when {
        expression.function.isConstant -> expression.function.written
        // `kotlin.math` has `pow` as a function of its base: `2.0.pow(3)`.
        expression.function == MathFunction.POW -> {
            val (base, exponent) = expression.arguments
            val written = argumentOf(base)
            "${if (base is Expression.Binary || base is Expression.Negation) "($written)" else written}.pow(${kotlinOf(exponent)})"
        }
        else -> "${expression.function.written}(${expression.arguments.joinToString { argumentOf(it) }})"
    }
}

/** A maths function's argument: a plain whole number written as the `Double` the function takes, `2.0`. */
private fun argumentOf(expression: Expression): String =
    if (expression is Expression.Literal && expression.unit == null && expression.number.text.all { it.isDigit() }) {
        "${expression.number.text}.0"
    } else {
        kotlinOf(expression)
    }

internal fun kotlinOf(solid: Solid): String = when (solid) {
    is Solid.Extrusion -> {
        require(solid.plane == Plane.XY) { "Kotlin scripts make extrusions on the XY plane, not ${solid.plane}" }
        val primitive = when (val profile = solid.profile) {
            is Profile.Rectangle -> "box(${kotlinOf(profile.width)}, ${kotlinOf(profile.height)}, ${kotlinOf(solid.distance)})"
            is Profile.Circle -> "cylinder(${kotlinOf(profile.radius)}, ${kotlinOf(solid.distance)})"
        }
        if (solid.origin == Point.ORIGIN) primitive else "$primitive.move(${solid.origin.coordinates.joinToString { kotlinOf(it) }})"
    }
    is Solid.Moved -> "${kotlinOf(solid.solid)}.move(${solid.offset.coordinates.joinToString { kotlinOf(it) }})"
    is Solid.Rotated -> {
        require(solid.axis == Axis.Z) { "Kotlin scripts rotate about the Z axis, not ${solid.axis}" }
        "${kotlinOf(solid.solid)}.rotateZ(${kotlinOf(solid.angle)})"
    }
    is Solid.Union -> "union(${solid.solids.joinToString { kotlinOf(it) }})"
    is Solid.Subtraction -> "cut(${(listOf(solid.target) + solid.tools).joinToString { kotlinOf(it) }})"
    is Solid.Intersection -> "intersect(${solid.solids.joinToString { kotlinOf(it) }})"
}
