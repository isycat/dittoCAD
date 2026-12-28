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

/**
 * A script that declares [declarations]: each sketch input as a property delegated to `sketch`, each parameter as one
 * delegated to `param`, then each volume.
 */
internal fun kotlinOf(declarations: Declarations): String =
    declarations.sketches.joinToString("") { "val ${it.name} by ${Declarer.SKETCH.written}()\n" } +
        declarations.inputs.joinToString("") { "val ${it.name} by ${Declarer.FACE.written}()\n" } +
        declarations.parameters.joinToString("") { "val ${it.name} by ${declarerOf(it).written}(${kotlinOf(it.value)})\n" } +
        declarations.bodies.joinToString("") { volumeOf(it.name, kotlinOf(it.solid)) + "\n" }

/**
 * A volume as a script declares it: a property delegated to `volume`, `val block by volume(...)`, unless its name is a
 * word Kotlin or the modelling API has taken, `volume("box", ...)`.
 */
private fun volumeOf(name: String, solid: String): String = if (name in KEYWORDS || name in API_NAMES) {
    "${Declarer.VOLUME.written}(\"$name\", $solid)"
} else {
    "val $name by ${Declarer.VOLUME.written}($solid)"
}

/** The names the modelling API gives scripts: its functions, constants and units. */
private val API_NAMES: Set<String> by lazy {
    ModellingModule(RunSlot()).let { api ->
        api.functions.map { it.functionName } + api.globalProperties.map { it.declaredName } + api.properties.map { it.declaredName }
    }.toSet()
}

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

/** A revolution as a script writes it: `revolve(rectangle(...).at(...), angle)`. */
private fun revolutionOf(solid: Solid.Revolution): String {
    val profile = when (val shape = solid.profile) {
        is Profile.Rectangle -> "rectangle(${kotlinOf(shape.width)}, ${kotlinOf(shape.height)})"
        is Profile.Circle -> "circle(${kotlinOf(shape.radius)})"
        is Profile.Polygon -> "polygon(${polygonArguments(shape)})"
        is Profile.Faced -> error("a script turns a sketch's regions, not a face's")
        is Profile.Sketched -> {
            val about = when {
                solid.line != null -> "${shape.input}.line(\"${solid.line}\"), "
                solid.axis == Axis.Y -> ""
                else -> "${solid.axis.name}, "
            }
            val regions = shape.regions.orEmpty().joinToString("") { ", \"$it\"" }
            return "revolve(${shape.input}, $about${kotlinOf(solid.angle)}$regions)"
        }
    }
    val placed = if (solid.x == Expression.ZERO_LENGTH && solid.y == Expression.ZERO_LENGTH) {
        profile
    } else {
        "$profile.at(${kotlinOf(solid.x)}, ${kotlinOf(solid.y)})"
    }
    return "revolve($placed, ${kotlinOf(solid.angle)})"
}

/** An extrusion as a script writes it: `box(...)` or `cylinder(...)`, drawn on its plane, moved to its origin. */
private fun extrusionOf(solid: Solid.Extrusion): String {
    val made = when (val profile = solid.profile) {
        is Profile.Rectangle -> "box(${kotlinOf(profile.width)}, ${kotlinOf(profile.height)}, ${kotlinOf(solid.distance)})"
        is Profile.Circle -> "cylinder(${kotlinOf(profile.radius)}, ${kotlinOf(solid.distance)})"
        is Profile.Polygon -> "prism(${polygonArguments(profile, solid.distance)})"
        is Profile.Faced -> "extrude(${profile.input}, ${kotlinOf(solid.distance)})"
        is Profile.Sketched ->
            "extrude(${(listOf(profile.input, kotlinOf(solid.distance)) + profile.regions.orEmpty().map { "\"$it\"" }).joinToString()})"
    }
    val drawn = if (solid.plane == Plane.XY) made else "$made.on(${solid.plane.name})"
    return if (solid.origin == Point.ORIGIN) drawn else "$drawn.move(${solid.origin.coordinates.joinToString { kotlinOf(it) }})"
}

/**
 * A polygon's arguments as a script writes them, its radius, sides and [height] where it has one, then its angle unless
 * it is none, then each of its walls where it is no longer regular, the angle written before them.
 */
private fun polygonArguments(polygon: Profile.Polygon, height: Expression? = null): String {
    val unturned = (polygon.angle as? Expression.Literal)?.number?.toDouble() == 0.0 && polygon.walls.isEmpty()
    return (
        listOfNotNull(kotlinOf(polygon.radius), kotlinOf(polygon.sides), height?.let(::kotlinOf)) +
            listOfNotNull(kotlinOf(polygon.angle).takeUnless { unturned }) + polygon.walls.map(::kotlinOf)
        ).joinToString()
}

/** A gear as a script writes it, `gear(2.mm, 20, 10.mm, helix = 20.deg)`: each size it is not made with as nothing named. */
private fun gearOf(solid: Solid.Gear): String {
    val (function, size) = when (solid.kind) {
        Solid.Gear.GearKind.EXTERNAL -> (if (solid.bevel == null) "gear" else "bevelGear") to "bore"
        Solid.Gear.GearKind.INTERNAL -> "internalGear" to "rim"
        Solid.Gear.GearKind.RACK -> "rack" to "back"
    }.let { (function, size) -> (if (solid.herringbone) "herringbone${function.replaceFirstChar(Char::uppercase)}" else function) to size }
    val given = listOf(kotlinOf(solid.module), kotlinOf(solid.teeth), kotlinOf(solid.width)) +
        listOfNotNull(solid.bevel?.mateTeeth?.let(::kotlinOf), kotlinOf(solid.helix).takeIf { solid.herringbone })
    val named = listOf(
        "shaftAngle" to solid.bevel?.shaftAngle,
        size to solid.size,
        "pressureAngle" to solid.pressureAngle,
        "helix" to solid.helix.takeUnless { solid.herringbone },
        "shift" to solid.shift.takeUnless { solid.kind == Solid.Gear.GearKind.RACK },
        "backlash" to solid.backlash,
    ).mapNotNull { (name, value) -> value?.let(::kotlinOf)?.takeUnless { it in GEAR_DEFAULTS[name].orEmpty() }?.let { "$name = $it" } }
    return "$function(${(given + named).joinToString()})"
}

/** How a gear's sizes are written when it is not made with them, each left out of its call. */
private val GEAR_DEFAULTS = mapOf(
    "bore" to setOf("0.mm", "0"),
    "pressureAngle" to setOf("20.deg"),
    "shaftAngle" to setOf("90.deg"),
    "helix" to setOf("0.deg", "0"),
    "shift" to setOf("0", "0.0"),
    "backlash" to setOf("0.mm", "0"),
)

private fun wormOf(solid: Solid.Gear, worm: Solid.Gear.Worm): String {
    val function = if (worm.mateStarts == null) "worm" else "wormWheel"
    val arguments = listOfNotNull(
        worm.mateStarts ?: solid.teeth,
        worm.lead,
        worm.pitchRadius,
        solid.teeth.takeIf { worm.mateStarts != null },
        solid.width,
    ).map(::kotlinOf)
    val options = listOf("pressureAngle" to solid.pressureAngle, "backlash" to solid.backlash).mapNotNull { (name, value) ->
        kotlinOf(value).takeUnless { it in GEAR_DEFAULTS.getValue(name) }?.let { "$name = $it" }
    }
    return "$function(${(arguments + options).joinToString()})"
}

internal fun kotlinOf(solid: Solid): String = when (solid) {
    is Solid.Gear -> solid.worm?.let { wormOf(solid, it) } ?: gearOf(solid)
    is Solid.Revolution -> revolutionOf(solid)
    is Solid.Extrusion -> extrusionOf(solid)
    is Solid.Sphere -> "sphere(${kotlinOf(solid.radius)})".let { ball ->
        if (solid.centre == Point.ORIGIN) ball else "$ball.move(${solid.centre.coordinates.joinToString { kotlinOf(it) }})"
    }
    is Solid.Moved -> "${kotlinOf(solid.solid)}.move(${solid.offset.coordinates.joinToString { kotlinOf(it) }})"
    is Solid.Rotated -> {
        require(solid.axis == Axis.Z) { "Kotlin scripts rotate about the Z axis, not ${solid.axis}" }
        "${kotlinOf(solid.solid)}.rotateZ(${kotlinOf(solid.angle)})"
    }
    is Solid.Pattern -> "${kotlinOf(solid.solid)}.pattern(${kotlinOf(solid.count)}, ${kotlinOf(solid.step)})"
    is Solid.Mirrored -> {
        val offset = if (solid.offset == Expression.ZERO_LENGTH) "" else ", ${kotlinOf(solid.offset)}"
        "${kotlinOf(solid.solid)}.mirror(${solid.plane.name}$offset)"
    }
    is Solid.CutByPlane -> {
        val offset = if (solid.offset == Expression.ZERO_LENGTH) "" else ", ${kotlinOf(solid.offset)}"
        "${kotlinOf(solid.solid)}.cut(${if (solid.flipped) "-" else ""}${solid.plane.name}$offset)"
    }
    is Solid.Blended -> {
        val call = if (solid.rounding == Solid.Blended.Rounding.FILLET) "fillet" else "chamfer"
        "${kotlinOf(solid.solid)}.$call(${(listOf(kotlinOf(solid.size)) + solid.faces.map { "\"$it\"" }).joinToString()})"
    }
    is Solid.Shelled -> "${kotlinOf(solid.solid)}.shell(${(
        listOf(kotlinOf(solid.thickness)) + solid.open.map {
            "\"$it\""
        }
        ).joinToString()})"
    is Solid.Drafted -> "${kotlinOf(solid.solid)}.draft(${(listOf(kotlinOf(solid.angle)) + solid.faces.map { "\"$it\"" }).joinToString()})"
    is Solid.Union -> "union(${solid.solids.joinToString { kotlinOf(it) }})"
    is Solid.Subtraction -> "cut(${(listOf(solid.target) + solid.tools).joinToString { kotlinOf(it) }})"
    is Solid.Intersection -> "intersect(${solid.solids.joinToString { kotlinOf(it) }})"
}

/** How a pattern places its copies, as a script writes it: `along(X, 15.mm)`, `around(Z, 90.deg).at(10.mm, 0.mm, 0.mm)`. */
private fun kotlinOf(step: Solid.Pattern.Step): String = when (step) {
    is Solid.Pattern.Step.Along -> "along(${step.axis.name}, ${kotlinOf(step.spacing)})"
    is Solid.Pattern.Step.Path -> "path(${(listOf(step.input) + step.curves.map { "\"$it\"" }).joinToString()})"
    is Solid.Pattern.Step.Around -> {
        val around = "around(${step.axis.name}, ${kotlinOf(step.angle)})"
        if (step.origin == Point.ORIGIN) around else "$around.at(${step.origin.coordinates.joinToString { kotlinOf(it) }})"
    }
}
