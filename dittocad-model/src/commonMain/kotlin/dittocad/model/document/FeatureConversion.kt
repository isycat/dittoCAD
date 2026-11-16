package dittocad.model.document

import dittocad.code.Frontend
import dittocad.code.extrusions
import dittocad.code.revolutions
import dittocad.code.units.Quantity

/** A part with one feature converted between its visual and its code form, or why it was not. */
sealed interface FeatureConversion {
    /**
     * It converts: [part] is the part with the feature in its other form, made when first asked for, so asking whether
     * a feature converts, as the selection's actions do at every edit, rewrites nothing of the part.
     */
    class Done(make: () -> Part) : FeatureConversion {
        private val converted = lazy(make)

        val part: Part by converted

        /** Whether [part] was asked for, and so made. */
        val made: Boolean get() = converted.isInitialized()
    }

    data class Refused(val reason: String) : FeatureConversion
}

/**
 * This part with [feature] in its other form, visual or code, as [scripts] writes and reads code, [values] the
 * parameters in the part's scope: the same instructions, so the same solid. The parameters a script declared join the
 * part's. Every reference elsewhere to a face the feature made, or to its volume, names that face or volume of the new
 * form, so what reads it reads the same thing. Refused, saying why, where no exact equivalent exists.
 */
fun Part.converting(feature: FeatureId, scripts: Frontend, values: Map<String, Quantity>): FeatureConversion {
    val original = features.firstOrNull { it.id == feature } ?: return FeatureConversion.Refused("no feature ${feature.value}")
    val converted = when (val conversion = otherFormOf(original, scripts, values)) {
        is Conversion.NotConvertible -> return FeatureConversion.Refused(conversion.reason)
        is Conversion.Converted -> conversion
    }
    val clash = converted.parameters.firstOrNull { added -> parameters.any { it.name == added.name } }
    val code = converted.definition as? CodeFeature ?: original.definition as CodeFeature
    val volume = scripts.structureOf(code.source, values).valueOrNull()?.declarations?.bodies?.singleOrNull()
    val made = volume?.solid?.let { solid -> (solid.extrusions.map { it.name } + solid.revolutions.map { it.name }).singleOrNull() }
    return when {
        clash != null -> FeatureConversion.Refused("the part already has a parameter named ${clash.name}")
        volume == null || made == null -> FeatureConversion.Refused("the script does not run as one volume")
        else -> FeatureConversion.Done {
            withConverted(feature, converted, CodeNames(feature, "${feature.value}/${volume.name}", "${feature.value}/$made"))
        }
    }
}

/** [original]'s other form: a script's visual one, a visual feature's code one. */
private fun otherFormOf(original: Feature, scripts: Frontend, values: Map<String, Quantity>): Conversion =
    when (val definition = original.definition) {
        is CodeFeature -> when {
            definition.origin != AT_ORIGIN -> Conversion.NotConvertible("a script placed at an origin of its own has no visual form yet")
            else -> Conversions(scripts).toVisual(definition, values)
        }
        else -> Conversions(scripts).toCode(original)
    }

/** This part with [feature] defined as [converted] says, its parameters added, and what reads it renamed by [names]. */
private fun Part.withConverted(feature: FeatureId, converted: Conversion.Converted, names: CodeNames): Part {
    val rename = if (converted.definition is CodeFeature) names::toCode else names::toVisual
    val withParameters = converted.parameters.fold(this) { part, added -> part.withParameter(added.name, added.expression) }
    return withParameters.copy(
        features = withParameters.features.map { other ->
            when {
                other.id == feature -> other.copy(definition = converted.definition)
                other.definition is CodeFeature -> other.copy(definition = inputsRenamed(other.definition, rename))
                else -> other.copy(definition = DocumentFormat.rewritingNames(other.definition, rename))
            }
        },
    )
}

/**
 * The names a visual extrusion [feature] gives its volume and faces, `F1` and `F1.top`, against those its code form
 * gives them: its volume [volume], `F1/plate`, and its faces after the box or cylinder [made], `F1/plate.box0.top`.
 */
private class CodeNames(feature: FeatureId, private val volume: String, private val made: String) {
    private val visual = Regex("""(?<![A-Za-z0-9_/.])${Regex.escape(feature.value)}(?![A-Za-z0-9_/])(\.)?""")
    private val codeFaces = Regex("""(?<![A-Za-z0-9_/.])${Regex.escape(made)}(?![A-Za-z0-9_])""")
    private val codeVolume = Regex("""(?<![A-Za-z0-9_/.])${Regex.escape(volume)}(?![A-Za-z0-9_.])""")
    private val id = feature.value

    /** [text] with the visual names written as the code form's. */
    fun toCode(text: String): String = visual.replace(text) { if (it.groupValues[1].isEmpty()) volume else "$made." }

    /** [text] with the code form's names written as the visual one's. */
    fun toVisual(text: String): String = codeVolume.replace(codeFaces.replace(text, id), id)
}

/** [definition], a script, with the faces it reads renamed by [rename]; its source stays as written. */
private fun inputsRenamed(definition: CodeFeature, rename: (String) -> String): CodeFeature =
    (DocumentFormat.rewritingNames(definition.copy(source = ""), rename) as CodeFeature).copy(source = definition.source)
