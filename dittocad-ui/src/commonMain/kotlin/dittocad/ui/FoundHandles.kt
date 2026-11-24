package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId

/**
 * The drag handles the selection shows, with the feature whose sizes they drag: a selected extrusion's, with the move
 * handle at a selected feature's origin where it has one, or the one that moves a selected face of an extrusion along
 * its normal; a selected element's or part's move handle, of no feature, null. None while a sketch is open, nor
 * while the move tool waits for a click on the model.
 */
internal fun handlesShown(session: Session): Pair<FeatureId?, List<Handle>>? = session.handlesKept.found?.facing(session.view.camera.facing)

/**
 * The handles [session]'s selection shows ([handlesFound]), found again only where what they are found from changed:
 * never as the view only turns, which chooses only the side of each size shown ([FoundHandles.facing]).
 */
internal class HandlesKept(session: Session) {
    val found: FoundHandles? by derivedStateOf {
        workedOut++
        handlesFound(session)
    }

    /** How many times they were found: work, counted. */
    var workedOut = 0
        private set
}

// Each handle shown whichever way the view looks.
internal fun Pair<FeatureId?, List<Handle>>.alone() = first to second.map { listOf(it) }

/**
 * The handles a selection shows, made by [maker]: of each of [sides], those of one size from either side as they are
 * found and as they drag, the one turned most to the eye shown where it drags; with [shownEmpty], none at all still
 * shown as such.
 */
internal class FoundHandles(
    private val maker: FeatureId?,
    private val sides: List<Pair<List<Handle>, List<Handle>>>,
    private val shownEmpty: Boolean = false,
) {
    // The last shown, and the way the eye looked then: asked again for the same view, they are not chosen again.
    private var looked: Vec3? = null
    private var shown: Pair<FeatureId?, List<Handle>>? = null

    /** Those shown to an eye looking [facing]; null where none drags. */
    fun facing(facing: Vec3): Pair<FeatureId?, List<Handle>>? {
        if (facing == looked) return shown
        val handles = sides.mapNotNull { (found, dragged) ->
            var best = 0
            for (at in 1 until found.size) if ((found[at].direction dot facing) > (found[best].direction dot facing)) best = at
            dragged[best].takeIf { it.drags }
        }
        return (maker to handles).takeIf { shownEmpty || handles.isNotEmpty() }.also {
            looked = facing
            shown = it
        }
    }
}
