package dittocad.model.document

import dittocad.model.code.BodyDeclaration
import dittocad.model.code.Call
import dittocad.model.code.CodeException
import dittocad.model.code.Expr
import dittocad.model.code.ParamDeclaration
import dittocad.model.code.Program
import dittocad.model.code.Span
import dittocad.model.code.parseProgram

/** The result of converting a feature between its visual and its code form. */
sealed interface Conversion {
    /** The other form, and the parameters it needs added to the document. */
    data class Converted(val definition: FeatureDefinition, val parameters: List<Parameter> = emptyList()) : Conversion

    /** Why no equivalent exists; the feature stays editable in both forms through its controls and attached operations. */
    data class NotConvertible(val reason: String, val source: Span? = null) : Conversion
}

/** Converts features between visual and code definitions where an exact equivalent exists. */
object Conversions {
    fun toCode(feature: Feature): Conversion {
        val definition = feature.definition as? FeatureDefinition.Extrude
            ?: return Conversion.NotConvertible("the feature is already code")
        if (definition.operation != ExtrudeOperation.NewBody) {
            return Conversion.NotConvertible(
                "a cut or join acts on bodies other features make; a program builds its own bodies",
            )
        }
        if (definition.plane !=
            SketchPlane.XY
        ) {
            return Conversion.NotConvertible("only extrusions on the XY plane have a code form yet")
        }
        if (definition.distance.trimStart().startsWith("-")) {
            return Conversion.NotConvertible("an extrusion towards -Z has no code form yet")
        }
        val solid = when (val profile = definition.profile) {
            is ProfileDefinition.Rectangle -> "box(${profile.width}, ${profile.height}, ${definition.distance})"
            is ProfileDefinition.Circle -> "cylinder(${profile.radius}, ${definition.distance})"
        }
        val (x, y, z) = definition.origin
        return Conversion.Converted(
            FeatureDefinition.Code("body ${identifier(feature.name)} = move($solid, $x, $y, $z)\n"),
        )
    }

    fun toVisual(definition: FeatureDefinition.Code): Conversion {
        val program = try {
            parseProgram(definition.source)
        } catch (failure: CodeException) {
            return Conversion.NotConvertible(failure.diagnostic.message, failure.diagnostic.span)
        }
        val bodies = program.statements.filterIsInstance<BodyDeclaration>()
        val other = program.statements.firstOrNull { it !is BodyDeclaration && it !is ParamDeclaration }
        return when {
            bodies.size != 1 -> Conversion.NotConvertible(
                "the program declares ${bodies.size} bodies; an extrusion makes one",
            )
            other != null -> Conversion.NotConvertible("'${other.name}' has no visual equivalent", other.span)
            else -> extrusionOf(program, bodies.single())
        }
    }

    private fun extrusionOf(program: Program, body: BodyDeclaration): Conversion {
        val parameters = program.statements.filterIsInstance<ParamDeclaration>().map {
            Parameter(it.name, text(program, it.value))
        }
        val call =
            body.value as? Call
                ?: return Conversion.NotConvertible("the body is not built by one call", body.value.span)
        val moved = call.callee == "move"
        val solid = if (moved) call.arguments.firstOrNull()?.value as? Call else call
        val origin = if (moved) {
            call.arguments.drop(1).map {
                text(program, it.value)
            }
        } else {
            listOf("0 mm", "0 mm", "0 mm")
        }
        val arguments = solid?.arguments?.map { text(program, it.value) }.orEmpty()
        val extrusion = when (solid?.callee) {
            "box" -> FeatureDefinition.Extrude(
                ProfileDefinition.Rectangle(arguments[0], arguments[1]),
                arguments[2],
                origin = origin,
            )
            "cylinder" -> FeatureDefinition.Extrude(
                ProfileDefinition.Circle(arguments[0]),
                arguments[1],
                origin = origin,
            )
            else -> null
        }
        return extrusion?.let { Conversion.Converted(it, parameters) }
            ?: Conversion.NotConvertible(
                "only a box or a cylinder, moved or not, has an extrusion form",
                (solid ?: call).span,
            )
    }

    private fun text(program: Program, expression: Expr) =
        program.source.substring(expression.span.start, expression.span.end)

    private fun identifier(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9_]"), "_")
        return if (cleaned.firstOrNull()?.isLetter() == true) cleaned else "body_$cleaned"
    }
}
