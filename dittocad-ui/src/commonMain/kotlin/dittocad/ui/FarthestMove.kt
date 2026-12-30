package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.holding
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.bodyBeforeFaceMove
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.truncate

/**
 * Where face move [feature] failed moving its face further than its body allows: the fix that moves it as far as it
 * goes that way instead, its reach worked out aside when clicked, as a handle's is (it can take long on a large body).
 * Null for any other failure, or where the face is not there to move.
 */
internal fun Session.farthestMoveFix(feature: Feature): Fix? {
    val definition = feature.definition as? FaceMoveFeature ?: return null
    if (evaluation.outcomes[feature.id] !is FeatureOutcome.Failed) return null
    val asked = quantityOf(definition.distance, evaluation.parameters.inScope, Dimension.LENGTH)?.value?.takeIf { it != 0.0 } ?: return null
    val face = FaceName(definition.face.value)
    val on = evaluation.bodies.entries.firstOrNull { (id, body) ->
        (definition.body == null || id == definition.body) && body.solid.faceNamed(face) != null
    }?.key ?: return null
    return Fix(FARTHEST, working = { REACH_FINDING.takeIf { view.fixWorking == feature.id } }) {
        moveAsFarAsItGoes(feature, on, face, sign(asked))
    }
}

// Moves [face] of the volume [on] as far as it goes in the way [way] says, once that is worked out.
private fun Session.moveAsFarAsItGoes(feature: Feature, on: BodyId, face: FaceName, way: Double) {
    val body = evaluation.bodyBeforeFaceMove(part, face, on, feature.id) ?: return
    view.fixWorking = feature.id
    evaluations.runAside({ Shells.moveRange(body, face) }) { range ->
        if (view.fixWorking == feature.id) view.fixWorking = null
        val end = if (way > 0) range.endInclusive else range.start
        // Written short of the end, never past it: the end itself is the last place the move holds.
        val written = truncate(end * STEPS) / STEPS
        if (end.isFinite() && abs(written) > 0.0) {
            update(feature.id) { it.copy(definition = (it.definition as FaceMoveFeature).copy(distance = startingSize(written))) }
        }
    }
}

/**
 * Where [feature], holding rotations of faces, failed: the fix that rotates its last face as far as it goes that way
 * instead, from where it holds unrotated towards the angle asked ([SizeSearch]). Null for any other failure.
 */
internal fun Session.farthestTurnFix(feature: Feature): Fix? {
    val last = feature.rotationsHeld.lastOrNull() ?: return null
    if (evaluation.outcomes[feature.id] !is FeatureOutcome.Failed) return null
    val asked = sizeAsked(last.angle, Dimension.ANGLE) ?: return null
    return Fix(FARTHEST_TURN, working = { searchingFor(feature.id) }) {
        val search = SizeSearch(document, active, feature.id, ANGLE_STEP, evaluations.behindWidth) { holder, degrees ->
            holder.holding(holder.rotationsHeld.dropLast(1) + last.copy(angle = startingAngle(degrees / DEGREES)))
        }
        searchSize(search, 0.0, asked * DEGREES, Language.spoken.noRotationOfItHoldsSo())
    }
}

/**
 * Where fillet or chamfer [feature] failed: the fix that makes it as large as fits, below the size asked, found by
 * halving it until it holds and then growing it back as far as it goes ([SizeSearch]). Null for any other failure.
 */
internal fun Session.largestBlendFix(feature: Feature): Fix? {
    val asked = blendSizeFailed(feature) ?: return null
    return Fix(LARGEST, working = { searchingFor(feature.id) }) {
        // Begun as the failure showed, it is taken up where it stands: done already, most often, by the time it is pressed.
        val ahead = sizeAhead?.takeIf { it.document === document && it.feature == feature.id }
        if (ahead != null) {
            takeUp(ahead, NO_BLEND_SIZE)
        } else {
            searchSize(blendSearch(feature), lastBuilt(feature, asked), asked, NO_BLEND_SIZE, blendShort(feature))
        }
    }
}

/** The size [feature] asks for where it is a fillet or chamfer that failed; null otherwise. */
internal fun Session.blendSizeFailed(feature: Feature): Double? {
    val definition = feature.definition as? BlendFeature ?: return null
    if (evaluation.outcomes[feature.id] !is FeatureOutcome.Failed) return null
    return sizeAsked(definition.size, Dimension.LENGTH)?.takeIf { it > 0.0 }
}

/** How far short of fitting fillet or chamfer [feature] fell at the size it failed at, where the kernel measured it. */
internal fun Session.blendShort(feature: Feature): Double? = evaluation.problems.firstOrNull { it.feature == feature.id }?.short

/** The search for the largest size fillet or chamfer [feature] holds at, in the document as it now stands. */
internal fun Session.blendSearch(feature: Feature): SizeSearch {
    val sized = { blend: Feature, size: Double ->
        blend.copy(definition = (blend.definition as BlendFeature).copy(size = startingSize(size)))
    }
    // Each size tried makes the fillet alone, on what it is made from as the part has it, its files never read again.
    val order = evaluation.order
    val upTo = order.indexOf(feature.id).takeIf { it >= 0 }?.let { order.subList(0, it + 1).toSet() }
    val files = evaluator.takeIf { !evaluating }
    return SizeSearch(document, active, feature.id, LENGTH_STEP, evaluations.behindWidth, upTo, files, with = sized)
}

/** The size [feature] last built at, below or above the size it fails at now: where the search for one that fits starts. */
internal fun Session.lastBuilt(feature: Feature, failing: Double): Double? = builtSizes[feature.id]?.takeIf { it > 0.0 && it != failing }

/**
 * Keeps the size each fillet or chamfer of the open part that [proposed] changes builds at now, for [lastBuilt]: what
 * the user had before the size they typed that fails.
 */
internal fun Session.keepBuiltSizes(proposed: Document) {
    val next = proposed.partsById[active] ?: return
    val built = part.features.mapNotNull { feature ->
        val blend = feature.definition as? BlendFeature
        val kept = blend != null && next.featureOrNull(feature.id)?.definition != blend &&
            evaluation.outcomes[feature.id].let { it != null && it !is FeatureOutcome.Failed }
        if (kept) sizeAsked(checkNotNull(blend).size, Dimension.LENGTH)?.takeIf { it > 0.0 }?.let { feature.id to it } else null
    }
    if (built.isNotEmpty()) builtSizes = builtSizes + built
}

private val NO_BLEND_SIZE: String get() = Language.spoken.noSmallerSizeOfItHolds()

private fun Session.sizeAsked(expression: String, dimension: Dimension): Double? =
    quantityOf(expression, evaluation.parameters.inScope, dimension)?.value?.takeIf { it != 0.0 }

/** What the fixes that move or turn a face as far as it goes, and make a fillet or chamfer as large as fits, are called. */
val FARTHEST: String get() = Language.spoken.moveItAsFarAsIt()
val FARTHEST_TURN: String get() = Language.spoken.rotateItAsFarAsIt()
val LARGEST: String get() = Language.spoken.makeItAsLargeAsFits()

/** What the button of the fix that moves a face as far as it goes says while it finds how far that is. */
val REACH_FINDING: String get() = Language.spoken.findingHowFarItGoes()

// The finest steps the searches write a size to: a hundredth of a degree, a micrometre; degrees in a radian.
private const val ANGLE_STEP = 0.01
internal const val LENGTH_STEP = 0.001
private const val DEGREES = 180.0 / PI

// The finest step, per millimetre, a distance moved as far as it goes is written to.
private const val STEPS = 1_000.0
