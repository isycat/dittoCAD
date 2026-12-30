package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import dittocad.model.document.FeatureId
import dittocad.viewport.Camera

/**
 * The drag handles the selection shows, with the feature whose sizes they drag: a selected extrusion's, with the move
 * handle at a selected feature's origin where it has one, or the one that moves a selected face of an extrusion along
 * its normal; a selected element's or part's move handle, of no feature, null. None while a sketch is open, nor
 * while the move tool waits for a click on the model.
 */
internal fun handlesShown(session: Session): Pair<FeatureId?, List<Handle>>? = session.handlesKept.found?.seenBy(session.view.camera)

/**
 * The handles [session]'s selection shows ([handlesFound]), found again only where what they are found from changed:
 * never as the view only turns, which chooses only the side of each size shown and places a handle the view places
 * ([FoundHandles.seenBy]).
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
 * found and as they drag, the one turned most to the eye shown where it drags, standing where the view places it
 * ([Handle.turning]); with [shownEmpty], none at all still shown as such.
 */
internal class FoundHandles(
    private val maker: FeatureId?,
    private val sides: List<Pair<List<Handle>, List<Handle>>>,
    private val shownEmpty: Boolean = false,
) {
    /** Whether any handle here moves an origin on the GPU move gizmo. */
    val hasOrigin: Boolean = sides.any { (_, dragged) -> dragged.any { it.movesOrigin } }

    // Whether any is placed by the view; the last shown, and the view then: asked again for a view that places them
    // the same, they are not chosen again.
    private val turns = sides.any { (found, dragged) -> found.any { it.turning != null } || dragged.any { it.turning != null } }
    private var looked: Camera? = null
    private var shown: Pair<FeatureId?, List<Handle>>? = null

    /** Those shown as [camera] sees them; null where none drags. */
    fun seenBy(camera: Camera): Pair<FeatureId?, List<Handle>>? {
        looked?.takeIf { sameFor(it, camera) }?.let { return shown }
        val sight = if (turns) HandleSight(camera) else HandleSight.NONE
        val handles = sides.mapNotNull { (found, dragged) ->
            // A handle the view places is chosen by where it points for this view.
            fun turnedToEye(handle: Handle) = (if (handle.turning == null) handle else handle.seenBy(sight)).direction dot camera.facing
            var best = 0
            for (at in 1 until found.size) if (turnedToEye(found[at]) > turnedToEye(found[best])) best = at
            dragged[best].takeIf { it.drags }?.seenBy(sight)
        }
        return (maker to handles).takeIf { shownEmpty || handles.isNotEmpty() }.also {
            looked = camera
            shown = it
        }
    }

    /** Whether [camera] shows them as [before] did: looking the same way, and, where the view places any, turned the same. */
    private fun sameFor(before: Camera, camera: Camera): Boolean =
        camera.facing == before.facing && (!turns || (camera.right == before.right && camera.up == before.up))
}
