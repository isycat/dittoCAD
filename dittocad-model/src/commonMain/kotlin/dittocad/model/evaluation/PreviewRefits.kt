package dittocad.model.evaluation

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SnapLink

/** An edit of one solid, in its own frame, during a drag. */
sealed class PreviewEdit(val feature: FeatureId, val from: Body, val tolerance: Tolerance) {
    class Move internal constructor(feature: FeatureId, from: Body, tolerance: Tolerance, val face: FaceName, val distance: Double) :
        PreviewEdit(feature, from, tolerance)

    class Draft internal constructor(
        feature: FeatureId,
        from: Body,
        tolerance: Tolerance,
        val faces: Set<FaceName>,
        val angle: Double,
        val neutral: Frame,
    ) : PreviewEdit(feature, from, tolerance)
}

/** A drag's refits, owned by one evaluator. A pause runs the full evaluation without ending the drag. */
interface PreviewRefits {
    /** A checked preview for [edit], or null to make it in full. */
    fun refit(edit: PreviewEdit): Body?

    /** A successful full operation on a settled input during the drag. */
    fun made(edit: PreviewEdit, result: Body)

    /** Releases the drag's solids and recipes, on release or cancellation. */
    fun endGesture()
}

// A construction link reads the full planes it measures from, even through a compound anchor.
internal fun Solving.needsConstruction(part: Part): Boolean {
    fun reads(held: List<SnapLink>) = held.any { it.to.needsConstruction() }
    return links.any { (id, held) -> part.featureOrNull(id)?.definition is ConstructionFeature || reads(held) } ||
        elements.values.any(::reads) || sketched.values.any(::reads)
}

private fun Anchor.needsConstruction(): Boolean = when (this) {
    is Anchor.Construction, is Anchor.Meeting, is Anchor.Halfway, is Anchor.Square, is Anchor.Turned -> true
    is Anchor.Between -> ends.any { it.needsConstruction() }
    else -> false
}

internal class PreviewRun(private val provider: PreviewRefits) {
    var provisional = false
        private set

    private var used = false

    /** Links may retry an edit on a new input. The request keeps its mark even if the retry needs a full operation. */
    fun attempt() = apply { used = false }

    fun step(feature: FeatureId, tolerance: Tolerance) = Step(feature, tolerance)

    internal inner class Step(private val feature: FeatureId, private val tolerance: Tolerance) {
        fun move(from: Body, face: FaceName, distance: Double): Outcome<Body> =
            result(PreviewEdit.Move(feature, from, tolerance, face, distance)) {
                Shells.moveFace(from, face, distance, tolerance)
            }

        fun draft(from: Body, faces: Set<FaceName>, angle: Double, neutral: Frame): Outcome<Body> =
            result(PreviewEdit.Draft(feature, from, tolerance, faces, angle, neutral)) {
                Shells.draft(from, faces, angle, neutral, tolerance)
            }
    }

    private inline fun result(edit: PreviewEdit, full: () -> Outcome<Body>): Outcome<Body> {
        if (used) return full()
        val preview = provider.refit(edit)
        return if (preview != null) {
            used = true
            provisional = true
            Outcome.Done(preview)
        } else {
            full().also { if (!provisional && it is Outcome.Done) provider.made(edit, it.value) }
        }
    }
}
