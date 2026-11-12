package dittocad.model.document

import dittocad.code.Checked
import dittocad.code.Declarations
import dittocad.code.DeclaredBody
import dittocad.code.Frontend
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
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
    /** [feature]'s code form: an extrusion of a rectangle or a circle, on any plane, either way along its normal. */
    fun toCode(feature: Feature): Conversion {
        val definition = feature.definition as? ExtrudeFeature
            ?: return Conversion.NotConvertible(
                if (feature.definition is CodeFeature) "the feature is already code" else "a sketch has no code form yet",
            )
        if (definition.extent != Extent.Distance) return Conversion.NotConvertible("an extrusion without end has no code form yet")
        return when (val read = definition.instruction(feature.id.value)) {
            is Checked.Accepted -> codeOf(feature, read.value)
            is Checked.Rejected -> Conversion.NotConvertible(read.diagnostics.first().message)
            null -> Conversion.NotConvertible("an extrusion of a sketch has no code form yet")
        }
    }

    /** The visual form of a script that declares one extrusion, with the parameters it declares added to the part. */
    fun toVisual(definition: CodeFeature, parameters: Map<String, Quantity>): Conversion =
        when (val run = scripts.run(definition.source, parameters)) {
            is Checked.Rejected -> run.diagnostics.first().let { Conversion.NotConvertible(it.message, it.span) }
            is Checked.Accepted -> visualOf(run.value, definition.operation)
        }

    private fun codeOf(feature: Feature, extrusion: Solid.Extrusion): Conversion {
        val placed = extrusion.origin
        val solid = if (placed == Point.ORIGIN) extrusion else Solid.Moved(extrusion.copy(origin = Point.ORIGIN), placed)
        val body = DeclaredBody(identifier(feature.name), solid, Span(0, 0))
        val definition = feature.definition as ExtrudeFeature
        return Conversion.Converted(CodeFeature(scripts.write(Declarations(bodies = listOf(body))), definition.operation))
    }

    private fun visualOf(script: Script, operation: Operation): Conversion {
        val body = script.declarations.bodies.singleOrNull()
            ?: return Conversion.NotConvertible("the script declares ${script.declarations.bodies.size} volumes; an extrusion makes one")
        val (extrusion, origin) = when (val solid = body.solid) {
            is Solid.Extrusion -> solid to solid.origin
            is Solid.Moved -> (solid.solid as? Solid.Extrusion)?.takeIf { it.origin == Point.ORIGIN }?.let {
                it to solid.offset
            }
            else -> null
        } ?: return Conversion.NotConvertible("only a box or a cylinder, moved or not, has an extrusion form", body.span)
        val profile = when (val shape = extrusion.profile) {
            is Profile.Rectangle -> ProfileDefinition.Rectangle(shape.width.toMaths(), shape.height.toMaths())
            is Profile.Circle -> ProfileDefinition.Circle(shape.radius.toMaths())
        }
        return Conversion.Converted(
            ExtrudeFeature(
                profile,
                extrusion.distance.toMaths(),
                origin = origin.coordinates.map {
                    it.toMaths()
                },
                plane = SketchPlane.entries.first { it.plane == extrusion.plane },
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
