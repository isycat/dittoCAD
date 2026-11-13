package dittocad.model.document

import dittocad.code.Checked
import dittocad.code.Declarations
import dittocad.code.DeclaredBody
import dittocad.code.DeclaredInput
import dittocad.code.Expression
import dittocad.code.FaceValue
import dittocad.code.Frontend
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.extrusions
import dittocad.code.outlineInput
import dittocad.code.parseMaths
import dittocad.code.revolutions
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity

/** The result of converting a feature between its visual and its code form. */
sealed interface Conversion {
    /** The other form, and the parameters it needs added to the part. */
    data class Converted(val definition: FeatureDefinition, val parameters: List<Parameter> = emptyList()) : Conversion

    /** Why no equivalent exists; the feature stays editable in both forms through its controls and attached operations. */
    data class NotConvertible(val reason: String, val source: Span? = null) : Conversion
}

/**
 * What [source] declares, run as [values] say, each face it reads taken where the script's zero is: its structure, the
 * same wherever its faces lie, since what it reads of them stays a name.
 */
internal fun Frontend.structureOf(source: String, values: Map<String, Quantity>): Checked<Script> {
    val zero = Quantity(0.0, Dimension.LENGTH)
    return run(source, values, inputNames(source).associateWith { FaceValue(zero, zero, zero) })
}

/**
 * Converts features between visual and code definitions where an exact equivalent exists. Both forms stand for the same
 * instructions: an extrusion is the instruction a script declares for the same solid, written out in [scripts]'s
 * language, and a script converts back when what it declares is one extrusion.
 */
class Conversions(private val scripts: Frontend) {
    /**
     * [feature]'s code form: an extrusion of a rectangle or a circle, on any plane, either way along its normal, or an
     * extrusion or a revolve of a sketch's regions, the sketch staying as it is, bound to the script's sketch input.
     */
    fun toCode(feature: Feature): Conversion = when (val definition = feature.definition) {
        is ExtrudeFeature -> extrusionCodeOf(feature, definition)
        is RevolveFeature -> revolvedCodeOf(feature, definition)
        is CodeFeature -> Conversion.NotConvertible("the feature is already code")
        else -> Conversion.NotConvertible("this element has no code form yet")
    }

    private fun extrusionCodeOf(feature: Feature, definition: ExtrudeFeature): Conversion {
        if (definition.extent != Extent.Distance) return Conversion.NotConvertible("an extrusion without end has no code form yet")
        (definition.profile as? ProfileDefinition.Sketched)?.let { return sketchedCodeOf(feature, definition, it) }
        return when (val read = definition.instruction(feature.id.value)) {
            is Checked.Accepted -> codeOf(feature, read.value)
            is Checked.Rejected -> Conversion.NotConvertible(read.diagnostics.first().message)
            null -> (definition.profile as? ProfileDefinition.Face)?.let { facedCodeOf(feature, definition, it.link) }
                ?: Conversion.NotConvertible("an extrusion of a frozen outline has no code form yet")
        }
    }

    /** A script that sweeps the face [link] finds by [definition]'s distance, as a press-pull does: `extrude(base, 5.mm)`. */
    private fun facedCodeOf(feature: Feature, definition: ExtrudeFeature, link: FaceLink): Conversion {
        val distance = when (val parsed = parseMaths(definition.distance)) {
            is Checked.Accepted -> parsed.value
            is Checked.Rejected ->
                return Conversion.NotConvertible("distance '${definition.distance}': ${parsed.diagnostics.first().message}")
        }
        val name = identifier(feature.name)
        val input = if (name == BASE) "${BASE}_face" else BASE
        val body = DeclaredBody(name, Solid.Extrusion("", Profile.Faced(input), distance), Span(0, 0))
        val source = scripts.write(Declarations(bodies = listOf(body), inputs = listOf(DeclaredInput(input, Span(0, 0)))))
        return Conversion.Converted(CodeFeature(source, definition.operation, inputs = mapOf(input to link)))
    }

    /** The visual form of a script that declares one extrusion, with the parameters it declares added to the part. */
    fun toVisual(definition: CodeFeature, parameters: Map<String, Quantity>): Conversion =
        when (val run = scripts.structureOf(definition.source, parameters)) {
            is Checked.Rejected -> run.diagnostics.first().let { Conversion.NotConvertible(it.message, it.span) }
            is Checked.Accepted -> run.value.declarations.bodies.singleOrNull()?.let { sketchedVisualOf(it, definition) }
                ?: if (definition.inputs.isEmpty()) {
                    visualOf(run.value, definition)
                } else {
                    Conversion.NotConvertible("a script that reads where faces lie has no visual form")
                }
        }

    /**
     * A script that extrudes [profile]'s sketch by [definition]'s distance: `extrude(outline, 10.mm)`, `outline` bound to
     * the sketch.
     */
    private fun sketchedCodeOf(feature: Feature, definition: ExtrudeFeature, profile: ProfileDefinition.Sketched): Conversion {
        val distance = when (val parsed = parseMaths(definition.distance)) {
            is Checked.Accepted -> parsed.value
            is Checked.Rejected ->
                return Conversion.NotConvertible("distance '${definition.distance}': ${parsed.diagnostics.first().message}")
        }
        return sketchScript(feature, definition.operation, profile) { Solid.Extrusion("", it, distance) }
    }

    /**
     * A script that turns [definition]'s sketch regions by its angle about the sketch's own X or Y axis:
     * `revolve(outline, 360.deg)`, `outline` bound to the sketch. A turn about a line of the sketch has no code form yet.
     */
    private fun revolvedCodeOf(feature: Feature, definition: RevolveFeature): Conversion {
        val profile = definition.profile as? ProfileDefinition.Sketched
        val axis = definition.axis
        val angle = parseMaths(definition.angle)
        return when {
            profile == null -> Conversion.NotConvertible("a revolve of a frozen outline has no code form yet")
            axis is RevolveAxis.Fixed -> Conversion.NotConvertible("a revolve about a fixed line has no code form yet")
            angle is Checked.Rejected -> Conversion.NotConvertible("angle '${definition.angle}': ${angle.diagnostics.first().message}")
            else -> sketchScript(feature, definition.operation, profile) {
                val about = if ((axis as? RevolveAxis.OfSketch)?.direction ==
                    SketchDirection.X
                ) {
                    dittocad.code.Axis.X
                } else {
                    dittocad.code.Axis.Y
                }
                val line = (axis as? RevolveAxis.Line)?.line?.value
                Solid.Revolution("", it, Expression.ZERO_LENGTH, Expression.ZERO_LENGTH, (angle as Checked.Accepted).value, about, line)
            }
        }
    }

    /** A script whose one volume, named after [feature], [made] makes of [profile]'s sketch, bound to its sketch input. */
    private fun sketchScript(
        feature: Feature,
        operation: Operation,
        profile: ProfileDefinition.Sketched,
        made: (Profile.Sketched) -> Solid,
    ): Conversion {
        val name = identifier(feature.name)
        val input = if (name == OUTLINE) "${OUTLINE}_sketch" else OUTLINE
        val body = DeclaredBody(name, made(Profile.Sketched(input, profile.regions)), Span(0, 0))
        val source = scripts.write(Declarations(bodies = listOf(body), sketches = listOf(DeclaredInput(input, Span(0, 0)))))
        return Conversion.Converted(CodeFeature(source, operation, sketches = mapOf(input to profile.sketch)))
    }

    private fun codeOf(feature: Feature, extrusion: Solid.Extrusion): Conversion {
        val placed = extrusion.origin
        val solid = if (placed == Point.ORIGIN) extrusion else Solid.Moved(extrusion.copy(origin = Point.ORIGIN), placed)
        val body = DeclaredBody(identifier(feature.name), solid, Span(0, 0))
        val definition = feature.definition as ExtrudeFeature
        return Conversion.Converted(CodeFeature(scripts.write(Declarations(bodies = listOf(body))), definition.operation))
    }

    private fun visualOf(script: Script, code: CodeFeature): Conversion {
        val operation = code.operation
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
            is Profile.Sketched, is Profile.Faced -> error("a sketch's or a face's extrusion is converted as one")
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

    /**
     * The visual form of [body] where it extrudes a sketch's regions: a visual extrusion of the regions of the sketch
     * [code] binds its input to, or why it has none; null where [body] extrudes no sketch.
     */
    private fun sketchedVisualOf(body: DeclaredBody, code: CodeFeature): Conversion? {
        val swept = (body.solid.extrusions + body.solid.revolutions).firstOrNull { outlineOf(it) != null } ?: return null
        val profile = when (val shape = checkNotNull(outlineOf(swept))) {
            is Profile.Sketched -> code.sketches[shape.input]?.let { ProfileDefinition.Sketched(it, shape.regions) }
            is Profile.Faced -> code.inputs[shape.input]?.let { ProfileDefinition.Face(it) }
            else -> null
        }
        return when {
            body.solid != swept -> Conversion.NotConvertible(
                "a sketch or a face extruded or turned and changed has no visual form: it stays where the sketch or the face lies",
                body.span,
            )
            profile == null -> Conversion.NotConvertible("nothing is picked for '${outlineOf(swept)?.outlineInput}'", body.span)
            else -> Conversion.Converted(visualFeatureOf(swept, profile, code.operation))
        }
    }

    private fun outlineOf(solid: Solid): Profile? = when (solid) {
        is Solid.Extrusion -> solid.profile
        is Solid.Revolution -> solid.profile
        else -> null
    }?.takeIf { it.outlineInput != null }

    /** The visual extrusion or revolve of [profile] that [solid], an extrusion or a revolution of a sketch, stands for. */
    private fun visualFeatureOf(solid: Solid, profile: ProfileDefinition, operation: Operation): FeatureDefinition = when (solid) {
        is Solid.Revolution -> RevolveFeature(
            profile,
            solid.line?.let { RevolveAxis.Line(SketchCurveId(it)) }
                ?: RevolveAxis.OfSketch(if (solid.axis == dittocad.code.Axis.X) SketchDirection.X else SketchDirection.Y),
            solid.angle.toMaths(),
            operation,
        )
        else -> ExtrudeFeature(profile, (solid as Solid.Extrusion).distance.toMaths(), operation = operation)
    }

    private companion object {
        /** The sketch input a converted extrusion of a sketch declares. */
        const val OUTLINE = "outline"

        /** The face input a converted extrusion from a face declares. */
        const val BASE = "base"

        fun identifier(name: String): String {
            val cleaned = name.replace(Regex("[^A-Za-z0-9_]"), "_")
            return if (cleaned.firstOrNull()?.isLetter() == true) cleaned else "body_$cleaned"
        }
    }
}
