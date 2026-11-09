package dittocad.model.document

import dittocad.code.Checked
import dittocad.code.Declarations
import dittocad.code.DeclaredBody
import dittocad.code.Evaluated
import dittocad.code.Frontend
import dittocad.code.Plane
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.evaluate
import dittocad.code.toMaths
import dittocad.code.units.Quantity

/** The result of converting a feature between its visual and its code form. */
sealed interface Conversion {
    /** The other form, and the parameters it needs added to the part. */
    data class Converted(val definition: FeatureDefinition, val parameters: List<Parameter> = emptyList()) : Conversion

    /** Why no equivalent exists; the feature stays editable in both forms through its controls and attached operations. */
    data class NotConvertible(val reason: String, val source: Span? = null) : Conversion
}

/**
 * Converts features between visual and code definitions where an exact equivalent exists. Both forms stand for the same
 * instructions: an extrusion is the instruction a script declares for the same solid, written out in [scripts]'s
 * language, and a script converts back when what it declares is one extrusion.
 */
class Conversions(private val scripts: Frontend) {
    /** [feature]'s code form; [parameters] are the values in the part's scope, which decide the extrusion's direction. */
    fun toCode(feature: Feature, parameters: Map<String, Quantity>): Conversion {
        val definition = feature.definition as? FeatureDefinition.Extrude
            ?: return Conversion.NotConvertible(
                if (feature.definition is FeatureDefinition.Code) "the feature is already code" else "a sketch has no code form yet",
            )
        val read = definition.instruction(feature.id.value)
        val refusal = when {
            read == null -> "an extrusion of a sketch has no code form yet"
            definition.plane != SketchPlane.XY -> "only extrusions on the XY plane have a code form yet"
            else -> null
        }
        return refusal?.let { Conversion.NotConvertible(it) } ?: when (read) {
            is Checked.Accepted -> codeOf(feature, read.value, parameters)
            is Checked.Rejected -> Conversion.NotConvertible(read.diagnostics.first().message)
            null -> Conversion.NotConvertible("an extrusion of a sketch has no code form yet")
        }
    }

    /** The visual form of a script that declares one extrusion, with the parameters it declares added to the part. */
    fun toVisual(definition: FeatureDefinition.Code, parameters: Map<String, Quantity>): Conversion =
        when (val run = scripts.run(definition.source, parameters)) {
            is Checked.Rejected -> run.diagnostics.first().let { Conversion.NotConvertible(it.message, it.span) }
            is Checked.Accepted -> visualOf(run.value, definition.operation)
        }

    private fun codeOf(feature: Feature, extrusion: Solid.Extrusion, parameters: Map<String, Quantity>): Conversion =
        when (val distance = extrusion.distance.evaluate(parameters::get)) {
            is Evaluated.Failed -> Conversion.NotConvertible("distance '${extrusion.distance.toMaths()}': ${distance.reason}")
            is Evaluated.Value -> if (distance.quantity.value < 0.0) {
                Conversion.NotConvertible("an extrusion towards -Z has no code form yet")
            } else {
                val solid = Solid.Moved(extrusion.copy(origin = Point.ORIGIN), extrusion.origin)
                val body = DeclaredBody(identifier(feature.name), solid, Span(0, 0))
                val definition = feature.definition as FeatureDefinition.Extrude
                Conversion.Converted(FeatureDefinition.Code(scripts.write(Declarations(bodies = listOf(body))), definition.operation))
            }
        }

    private fun visualOf(script: Script, operation: Operation): Conversion {
        val body = script.declarations.bodies.singleOrNull()
            ?: return Conversion.NotConvertible("the script declares ${script.declarations.bodies.size} volumes; an extrusion makes one")
        val (extrusion, origin) = when (val solid = body.solid) {
            is Solid.Extrusion -> solid.takeIf { it.plane == Plane.XY }?.let { it to it.origin }
            is Solid.Moved -> (solid.solid as? Solid.Extrusion)?.takeIf { it.plane == Plane.XY && it.origin == Point.ORIGIN }?.let {
                it to
                    solid.offset
            }
            else -> null
        } ?: return Conversion.NotConvertible("only a box or a cylinder, moved or not, has an extrusion form", body.span)
        val profile = when (val shape = extrusion.profile) {
            is Profile.Rectangle -> ProfileDefinition.Rectangle(shape.width.toMaths(), shape.height.toMaths())
            is Profile.Circle -> ProfileDefinition.Circle(shape.radius.toMaths())
        }
        return Conversion.Converted(
            FeatureDefinition.Extrude(
                profile,
                extrusion.distance.toMaths(),
                origin = origin.coordinates.map {
                    it.toMaths()
                },
                operation = operation,
            ),
            script.declarations.parameters.map { Parameter(it.name, it.value.toMaths()) },
        )
    }

    private companion object {
        fun identifier(name: String): String {
            val cleaned = name.replace(Regex("[^A-Za-z0-9_]"), "_")
            return if (cleaned.firstOrNull()?.isLetter() == true) cleaned else "body_$cleaned"
        }
    }
}
