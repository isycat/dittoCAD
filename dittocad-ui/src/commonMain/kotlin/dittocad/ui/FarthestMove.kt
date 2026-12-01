package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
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
        (definition.body == null || id == definition.body) && body.faceNamed(face) != null
    }?.key ?: return null
    return Fix(FARTHEST) { moveAsFarAsItGoes(feature, on, face, sign(asked)) }
}

// Moves [face] of the volume [on] as far as it goes in the way [way] says, once that is worked out.
private fun Session.moveAsFarAsItGoes(feature: Feature, on: BodyId, face: FaceName, way: Double) {
    val body = evaluation.bodyBeforeFaceMove(part, face, on, feature.id) ?: return
    evaluations.runAside({ Shells.moveRange(body, face) }) { range ->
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
    return Fix(FARTHEST_TURN) {
        val search = SizeSearch(document, active, feature.id, ANGLE_STEP, evaluations.behindWidth) { holder, degrees ->
            holder.holding(holder.rotationsHeld.dropLast(1) + last.copy(angle = startingAngle(degrees / DEGREES)))
        }
        searchSize(search, 0.0, asked * DEGREES, "No rotation of it holds, so its angle is not why it fails")
    }
}

/**
 * Where fillet or chamfer [feature] failed: the fix that makes it as large as fits, below the size asked, found by
 * halving it until it holds and then growing it back as far as it goes ([SizeSearch]). Null for any other failure.
 */
internal fun Session.largestBlendFix(feature: Feature): Fix? {
    val definition = feature.definition as? BlendFeature ?: return null
    if (evaluation.outcomes[feature.id] !is FeatureOutcome.Failed) return null
    val asked = sizeAsked(definition.size, Dimension.LENGTH)?.takeIf { it > 0.0 } ?: return null
    return Fix(LARGEST) {
        val search = SizeSearch(document, active, feature.id, LENGTH_STEP, evaluations.behindWidth) { blend, size ->
            blend.copy(definition = (blend.definition as BlendFeature).copy(size = startingSize(size)))
        }
        searchSize(search, null, asked, "No smaller size of it holds, so its size is not why it fails")
    }
}

private fun Session.sizeAsked(expression: String, dimension: Dimension): Double? =
    quantityOf(expression, evaluation.parameters.inScope, dimension)?.value?.takeIf { it != 0.0 }

/** What the fixes that move or turn a face as far as it goes, and make a fillet or chamfer as large as fits, are called. */
const val FARTHEST = "Move it as far as it goes"
const val FARTHEST_TURN = "Rotate it as far as it goes"
const val LARGEST = "Make it as large as fits"

// The finest steps the searches write a size to: a hundredth of a degree, a micrometre; degrees in a radian.
private const val ANGLE_STEP = 0.01
private const val LENGTH_STEP = 0.001
private const val DEGREES = 180.0 / PI

// The finest step, per millimetre, a distance moved as far as it goes is written to.
private const val STEPS = 1_000.0
