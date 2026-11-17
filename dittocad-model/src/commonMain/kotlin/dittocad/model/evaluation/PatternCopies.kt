package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos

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
    // A copy along a path stands where the path turned and carried it, and one along a line on the model where that line
    // ran as it was made, which no number of the pattern's says alone: it stands there by the move it was made with.
    val byMove = definition.placement is Placement.Path || (definition.placement as? Placement.Along)?.along != null
    val moved = if (byMove) {
        (evaluation.outcomes[pattern] as? FeatureOutcome.Done)?.moves?.getOrNull(place - 2)?.let(::placementFrom)
    } else {
        placementOf(definition, place - 2, evaluation.parameters.inScope)
    } ?: return null
    // A copy is made as the pattern makes its copies: a volume of its own, placed where the copy stood, or added into or
    // cut from what it targets, its own numbers carried there, since only a volume of its own is placed.
    val cutOrAdded = definition.operation != Operation.NewBody
    val made = source.definition.operation?.let { source.definition.withOperation(definition.operation) } ?: source.definition
    val (defined, placement) = if (cutOrAdded) made.movedBy(moved.by) to null else made to moved
    val (added, copy) = adding("${source.name} $place", defined, feature.priority, feature.element)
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

/**
 * [motion], a rigid move, as a placement: turned about a line through the part's origin, fixed along the move's own axis,
 * by its angle, then carried by its lengths.
 */
private fun placementFrom(motion: Transform): VolumePlacement {
    val (r0, r1, r2) = Triple(motion.row0, motion.row1, motion.row2)
    val trace = r0.x + r1.y + r2.z
    val angle = acos(((trace - 1.0) / 2.0).coerceIn(-1.0, 1.0))
    val axis = when {
        angle <= ANGLE_EPSILON -> Vec3.Z
        PI - angle > ANGLE_EPSILON -> Vec3(r2.y - r1.z, r0.z - r2.x, r1.x - r0.y).normalized()
        // A half turn: the axis is the column of (R + I) / 2 that is longest.
        else -> listOf(
            Vec3(r0.x + 1.0, r1.x, r2.x),
            Vec3(r0.y, r1.y + 1.0, r2.y),
            Vec3(r0.z, r1.z, r2.z + 1.0),
        ).maxBy { it.length }.normalized()
    }
    val t = motion.translation
    return VolumePlacement(
        by = listOf(t.x, t.y, t.z).map { "${plain(it)} mm" },
        about = TurnAxis.Fixed(listOf(0.0, 0.0, 0.0), listOf(axis.x, axis.y, axis.z)),
        angle = if (angle <= ANGLE_EPSILON) VolumePlacement().angle else "${plain(angle * DEGREES_PER_HALF_TURN / PI)} deg",
    )
}

private const val ANGLE_EPSILON = 1e-12
private const val DEGREES_PER_HALF_TURN = 180.0
private const val PLACES = 1_000_000_000L

/** [value] written out in plain digits to nine places, no exponent, as an expression reads a number. */
private fun plain(value: Double): String {
    val scaled = kotlin.math.round(abs(value) * PLACES).toLong()
    if (scaled == 0L) return "0"
    val digits = (scaled % PLACES).toString().padStart(9, '0').trimEnd('0')
    return (if (value < 0) "-" else "") + (scaled / PLACES) + (if (digits.isEmpty()) "" else ".$digits")
}

/** Whether this stands where its own numbers put it, so carrying them carries it. */
private fun FeatureDefinition.movesBy(): Boolean = movedBy(listOf("1 mm", "1 mm", "1 mm")) != this

/** Each axis's terms added up, or nothing along it. */
private fun written(terms: List<List<String>>): List<String> = terms.mapIndexed { axis, added ->
    added.joinToString(" + ").ifEmpty { AT_ORIGIN[axis] }
}

/** The value [expression] gives with [parameters], in the model's units; null where it gives none. */
private fun numberOf(expression: String, parameters: Map<String, Quantity>): Double? =
    (evaluateExpression(expression, parameters) as? Checked.Accepted)?.value?.value?.takeIf { it.isFinite() }
