package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import kotlin.math.abs

/** The places of the copies pattern [pattern] made in [evaluation], 2 for the first, each a volume of its own. */
fun Part.copiesOf(pattern: FeatureId, evaluation: Evaluation): List<Int> {
    if (featureOrNull(pattern)?.definition !is PatternFeature) return emptyList()
    val created = (evaluation.outcomes[pattern] as? FeatureOutcome.Done)?.created.orEmpty()
    return created.mapNotNull { it.value.substringAfter("${pattern.value}/", "").toIntOrNull() }
}

/** The pattern and the place of the copy volume [body] is, where a pattern made it as a volume of its own; else null. */
fun Part.copyOf(body: BodyId): Pair<FeatureId, Int>? {
    val pattern = body.creator.takeIf { featureOrNull(it)?.definition is PatternFeature } ?: return null
    return body.value.substringAfter("${pattern.value}/", "").toIntOrNull()?.let { pattern to it }
}

/** Why copy [place] of pattern [pattern] cannot be unlinked into a feature of its own; null where it can. */
fun Part.whyNotUnlinkableCopy(pattern: FeatureId, place: Int): String? {
    val definition = featureOrNull(pattern)?.definition as? PatternFeature ?: return "it is not a pattern"
    val source = featureOrNull(definition.source)
    return when {
        place < 2 || place in definition.unlinked -> "the pattern makes no such copy"
        definition.operation != Operation.NewBody -> "its copies are added into one volume, not volumes of their own"
        definition.body != null -> "it repeats a volume as the features before it left it, which no feature makes alone"
        source == null -> "the feature it repeats is not there"
        source.placement != null -> "the feature it repeats is placed already, and a copy cannot be placed twice yet"
        definition.placement is Placement.Path -> "a copy along a path stands where the path puts it, which no placement says yet"
        else -> null
    }
}

/**
 * The part with copy [place] of pattern [pattern] unlinked: the pattern no longer makes it, and a copy of the feature it
 * repeats, made as a new volume, stands where the copy stood, placed there by the pattern's own spacing or angle; it
 * follows its own edits from then on, not the pattern's. What named the copy's faces and volume names the new
 * feature's. Returns it and the new feature; null where [whyNotUnlinkableCopy] says why not, or a number in
 * [evaluation] the pattern reads has no value.
 */
fun Part.unlinkingCopy(pattern: FeatureId, place: Int, evaluation: Evaluation): Pair<Part, FeatureId>? {
    if (whyNotUnlinkableCopy(pattern, place) != null || place !in copiesOf(pattern, evaluation)) return null
    val feature = feature(pattern)
    val definition = feature.definition as PatternFeature
    val source = feature(definition.source)
    val placement = placementOf(definition, place - 2, evaluation.parameters.inScope) ?: return null
    val made = source.definition.operation?.let { source.definition.withOperation(Operation.NewBody) } ?: source.definition
    val (added, copy) = adding("${source.name} $place", made, feature.priority, feature.element)
    val renames = listOf("${pattern.value}.$place.${source.id.value}" to copy.value, "${pattern.value}/$place" to copy.value)
    val rename = { text: String ->
        renames.fold(text) { written, (old, new) -> written.replace(Regex("${Regex.escape(old)}(?![0-9])"), new) }
    }
    val unlinked = added.features.map {
        when (it.id) {
            copy -> it.copy(placement = placement)
            pattern -> it.copy(definition = definition.copy(unlinked = (definition.unlinked + place).sorted()))
            else -> it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename))
        }
    }
    return added.copy(features = unlinked) to copy
}

/**
 * Where [definition]'s copy at [index] among its moves stands, as a placement written in the pattern's own expressions:
 * its row's step along or around, then its row's step across. Null where a number it reads has no value.
 */
private fun placementOf(definition: PatternFeature, index: Int, parameters: Map<String, Quantity>): VolumePlacement? {
    val count = numberOf(definition.count, parameters)?.toInt() ?: return null
    val (step, row) = if (index < count - 1) index + 1 to 0 else (index - (count - 1)).let { it % count to it / count + 1 }
    val by = AT_ORIGIN.indices.map { mutableListOf<String>() }
    val across = definition.across
    if (across != null && row > 0) by[across.axis.ordinal] += "(${across.spacing}) * $row"
    return when (val along = definition.placement) {
        is Placement.Along -> {
            if (step > 0) by[along.axis.ordinal] += "(${along.spacing}) * $step"
            VolumePlacement(by = written(by))
        }
        is Placement.Around -> {
            val turn = numberOf(along.angle, parameters) ?: return null
            val shares = if (abs(abs(turn) - Repeats.FULL_TURN) <= Tolerance.DEFAULT.angular) count else count - 1
            VolumePlacement(
                by = written(by),
                about = along.about ?: TurnAxis.Principal(along.axis, along.origin),
                angle = if (step > 0) "(${along.angle}) * $step / $shares" else VolumePlacement().angle,
            )
        }
        is Placement.Path -> null
    }
}

/** Each axis's terms added up, or nothing along it. */
private fun written(terms: List<List<String>>): List<String> = terms.mapIndexed { axis, added ->
    added.joinToString(" + ").ifEmpty { AT_ORIGIN[axis] }
}

/** The value [expression] gives with [parameters], in the model's units; null where it gives none. */
private fun numberOf(expression: String, parameters: Map<String, Quantity>): Double? =
    (evaluateExpression(expression, parameters) as? Checked.Accepted)?.value?.value?.takeIf { it.isFinite() }
