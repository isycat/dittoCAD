package dittocad.code.kotlin

import dittocad.code.Axis
import dittocad.code.ControlValue
import dittocad.code.Declarations
import dittocad.code.DeclaredParameter
import dittocad.code.Expression
import dittocad.code.Plane
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.bindsLooser

/** A script that declares [declarations]: each parameter as a property delegated to `param`, then each body. */
internal fun kotlinOf(declarations: Declarations): String =
    declarations.parameters.joinToString("") { "val ${it.name} by ${declarerOf(it).written}(${kotlinOf(it.value)})\n" } +
        declarations.bodies.joinToString("") { "${Declarer.BODY.written}(\"${it.name}\", ${kotlinOf(it.solid)})\n" }

/** The declarer a parameter is written with: its role's, unless its name already says the role. */
private fun declarerOf(parameter: DeclaredParameter): Declarer =
    parameter.role?.takeIf { it.named != parameter.name }?.let { role -> Declarer.entries.first { it.role == role } } ?: Declarer.PARAM

/** A control's value as a script writes it: `25.mm`, `-3`. */
internal fun kotlinOf(value: ControlValue): String =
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
    is Expression.Call -> "${expression.function.written}(${expression.arguments.joinToString { kotlinOf(it) }})"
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
    is Solid.Subtraction -> "subtract(${(listOf(solid.target) + solid.tools).joinToString { kotlinOf(it) }})"
    is Solid.Intersection -> "intersect(${solid.solids.joinToString { kotlinOf(it) }})"
}
