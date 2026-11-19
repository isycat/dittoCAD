package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.NO_TURN
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.UNSCALED
import dittocad.model.document.UNTURNED
import kotlin.math.abs

/** The places of the copies pattern [pattern] made in [evaluation], 2 for the first, each a volume of its own. */
fun Part.copiesOf(pattern: FeatureId, evaluation: Evaluation): List<Int> {
    val definition = featureOrNull(pattern)?.definition as? PatternFeature ?: return emptyList()
    val outcome = evaluation.outcomes[pattern] as? FeatureOutcome.Done ?: return emptyList()
    // Copies added into or cut from a volume are no volumes of their own: each place the pattern makes is one.
    if (definition.operation != Operation.NewBody) {
        val parameters = evaluation.parameters.inScope
        val count = numberOf(definition.count, parameters)?.toInt() ?: return emptyList()
        val rows = definition.across?.let { numberOf(it.count, parameters)?.toInt() } ?: 1
        return (2..count * rows).filter { it !in definition.unlinked }
    }
    return outcome.created.mapNotNull { it.value.substringAfter("${pattern.value}/", "").toIntOrNull() }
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
        definition.body != null -> "it repeats a volume as the features before it left it, which no feature makes alone"
        source == null -> "the feature it repeats is not there"
        definition.operation != Operation.NewBody && source.definition.operation == null ->
            "the feature it repeats does not add or cut, so a copy of it could not"
        definition.operation != Operation.NewBody && definition.placement !is Placement.Along ->
            "its copies are cut or added turned, and a cut or an addition stands only where its own numbers put it"
        definition.operation != Operation.NewBody && !source.definition.movesBy() ->
            "the feature it repeats stands where what it is drawn on puts it, so a copy of it could not stand apart"
        else -> null
    }
}

/**
 * The part with copy [place] of pattern [pattern] unlinked: the pattern no longer makes it, and a copy of the feature it
 * repeats, made as a new volume, stands where the copy stood, placed there by the pattern's own spacing or angle, or
 * along a path or a line on the model by the numbers of the move that put it there; it follows its own edits from then
 * on, not the pattern's. What named the copy's faces and volume names the new
 * feature's. Returns it and the new feature; null where [whyNotUnlinkableCopy] says why not, or a number in
 * [evaluation] the pattern reads has no value.
 */
fun Part.unlinkingCopy(pattern: FeatureId, place: Int, evaluation: Evaluation): Pair<Part, FeatureId>? {
    if (whyNotUnlinkableCopy(pattern, place) != null || place !in copiesOf(pattern, evaluation)) return null
    val feature = feature(pattern)
    val definition = feature.definition as PatternFeature
    val source = feature(definition.source)
    val byMove = definition.standsByMove()
    val frame = evaluation.frameOf(feature.element)
    val moved = if (byMove) {
        (evaluation.outcomes[pattern] as? FeatureOutcome.Done)?.moves?.getOrNull(place - 2)?.let {
            standFrom(frame.inverse() after it after frame)
        }
    } else {
        standOf(definition, place - 2, evaluation.parameters.inScope)
    } ?: return null
    // A source moved by its own location and rotation is copied where it stands: the copy stands where the pattern's
    // step takes it from there, its own origin kept.
    val carried = carriedOf(moved, source, evaluation.parameters.inScope).getOrElse { return null }
    // A copy is made as the pattern makes its copies: a volume of its own, standing where the copy stood, or added into or
    // cut from what it targets, its own numbers carried there, since only a volume of its own is moved whole.
    val cutOrAdded = definition.operation != Operation.NewBody
    val made = source.definition.operation?.let { source.definition.withOperation(definition.operation) } ?: source.definition
    val defined = if (cutOrAdded && carried == null) made.movedBy(minus(moved.location, moved.origin)) else made
    val (added, copy) = adding("${source.name} $place", defined, feature.priority, feature.element)
    val renames = listOf("${pattern.value}.$place.${source.id.value}" to copy.value, "${pattern.value}/$place" to copy.value)
    val rename = { text: String ->
        renames.fold(text) { written, (old, new) -> written.replace(Regex("${Regex.escape(old)}(?![0-9])"), new) }
    }
    val unlinked = added.features.map {
        when (it.id) {
            copy -> it.standing(carried ?: moved, keep = carried == null && cutOrAdded)
            pattern -> it.copy(definition = definition.copy(unlinked = (definition.unlinked + place).sorted()))
            else -> it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename))
        }
    }
    return added.copy(features = unlinked) to copy
}

/**
 * Whether a copy stands by the move it was made with: one along a path stands where the path turned and carried it, and
 * one along a line on the model where that line ran as it was made, which no number of the pattern's says alone.
 */
private fun PatternFeature.standsByMove(): Boolean =
    placement is Placement.Path || (placement as? Placement.Along)?.along != null || (placement as? Placement.Around)?.about != null

/** This feature standing where [stand] says; as it stands where it [keep]s its place, its numbers carried instead. */
private fun Feature.standing(stand: Stand, keep: Boolean) =
    if (keep) this else copy(location = stand.location, rotation = stand.rotation, origin = stand.origin)

/** Where a copy stands: its [origin] at [location], turned by [rotation] through it. */
private class Stand(val location: List<String>, val rotation: List<String>, val origin: List<String> = AT_ORIGIN)

/**
 * Where [definition]'s copy at [index] among its moves stands, written in the pattern's own expressions: its row's step
 * along or around, then its row's step across. Null where a number it reads has no value.
 */
private fun standOf(definition: PatternFeature, index: Int, parameters: Map<String, Quantity>): Stand? {
    val count = numberOf(definition.count, parameters)?.toInt() ?: return null
    val (step, row) = if (index < count - 1) index + 1 to 0 else (index - (count - 1)).let { it % count to it / count + 1 }
    val by = AT_ORIGIN.indices.map { mutableListOf<String>() }
    val across = definition.across
    if (across != null && row > 0) by[across.axis.ordinal] += "(${across.spacing}) * $row"
    return when (val along = definition.placement) {
        is Placement.Along -> {
            if (step > 0) by[along.axis.ordinal] += "(${along.spacing}) * $step"
            Stand(written(by), UNTURNED)
        }
        is Placement.Around -> {
            val turn = numberOf(along.angle, parameters) ?: return null
            val shares = if (abs(abs(turn) - Repeats.FULL_TURN) <= Tolerance.DEFAULT.angular) count else count - 1
            val angle = if (step > 0) "(${along.angle}) * $step / $shares" else NO_TURN
            Stand(
                plus(along.origin, written(by)),
                UNTURNED.mapIndexed { axis, none ->
                    if (axis ==
                        along.axis.ordinal
                    ) {
                        angle
                    } else {
                        none
                    }
                },
                along.origin,
            )
        }
        is Placement.Path -> null
    }
}

/**
 * Where [step] takes [source], where its own location and rotation move it: null where they do not, or it is grown or
 * reflected; a failure where a number has no value.
 */
private fun carriedOf(step: Stand, source: Feature, parameters: Map<String, Quantity>): Result<Stand?> = when {
    !source.moved || source.scale.trim() != UNSCALED || source.mirroredIn != null -> Result.success(null)
    else -> carriedStand(step, source, parameters)?.let { Result.success(it) } ?: Result.failure(NoSuchElementException("no value"))
}

/** Where [step] takes [source] from where its own location and rotation put it, its origin kept; null where a number has no value. */
private fun carriedStand(step: Stand, source: Feature, parameters: Map<String, Quantity>): Stand? {
    var valued = true
    fun vector(written: List<String>, dimension: Dimension) = Locating.vectorOf(written, dimension, parameters, { valued = false }, "copy")
    val by = Locating.transformOf(
        vector(step.location, Dimension.LENGTH),
        vector(step.rotation, Dimension.ANGLE),
        vector(step.origin, Dimension.LENGTH),
    )
    val whole = by after Locating.transformOf(source, parameters) { valued = false }
    if (!valued) return null
    val origin = vector(source.origin, Dimension.LENGTH)
    return Stand(Locating.lengthsWritten(whole.point(origin)), Locating.anglesWritten(Locating.rotationOf(whole)), source.origin)
}

/** [motion], a rigid move in the copy's own scope, as where the copy stands: its origin at the scope's, carried and turned. */
private fun standFrom(motion: Transform): Stand =
    Stand(Locating.lengthsWritten(motion.translation), Locating.anglesWritten(Locating.rotationOf(motion)))

/** Whether this stands where its own numbers put it, so carrying them carries it. */
private fun FeatureDefinition.movesBy(): Boolean = movedBy(listOf("1 mm", "1 mm", "1 mm")) != this

/** Each axis's terms added up, or nothing along it. */
private fun written(terms: List<List<String>>): List<String> = terms.mapIndexed { axis, added ->
    added.joinToString(" + ").ifEmpty { AT_ORIGIN[axis] }
}

/** The value [expression] gives with [parameters], in the model's units; null where it gives none. */
private fun numberOf(expression: String, parameters: Map<String, Quantity>): Double? =
    (evaluateExpression(expression, parameters) as? Checked.Accepted)?.value?.value?.takeIf { it.isFinite() }
