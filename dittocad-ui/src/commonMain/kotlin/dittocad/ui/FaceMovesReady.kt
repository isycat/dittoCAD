package dittocad.ui

import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.construct.readyToMove
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName

/**
 * What the moves of a picked face keep from one to the next, made ready aside before a drag asks for them
 * ([readyToMove]): its first step once the pointer comes onto its handle, as its reach is, and while it is
 * dragged the step past where the walls beside it run on further, the way it goes, which would otherwise make it all
 * ready anew (a Voron toolhead's face: 1.9 s that step, 1.1 s made ready). Each is asked for once for its body, face,
 * reach and way, never on the window's thread. Work under way is dropped as soon as the pointer is on no handle and
 * holds none, or another pick is made, and asked for again when it is wanted again. What is made ready is what the
 * drag's own moves would work out, so the drag comes to the same bodies, only sooner.
 */
class FaceMovesReady(
    private val picked: () -> Any?,
    private val onHandle: () -> Boolean,
    private val aside: (() -> Boolean, (Boolean) -> Unit) -> Unit,
) {
    // What a drag that has not begun asks for, its first step either way, is not what one under way asks for, the next reach.
    private data class Asked(val body: Body, val face: FaceName, val reach: Double, val inward: Boolean, val begun: Boolean)

    // What is made ready or being made ready, oldest first, so each is asked for once and only the latest [KEPT] are kept.
    private val asked = LinkedHashSet<Asked>()

    /** Makes ready aside what a drag of [face] of [body], moved [from] now, asks for next. */
    fun ahead(body: Body, face: FaceName, from: Double) {
        val key = Asked(body, face, body.runOnReach(from), from < 0.0, from != 0.0)
        if (!asked.add(key)) return
        while (asked.size > KEPT) asked.remove(asked.first())
        val pick = picked()
        aside({ body.readyToMove(face, from) { onHandle() && picked() === pick } }) { made -> if (!made) asked.remove(key) }
    }

    private companion object {
        // How many are kept: a drag's reaches each way, for the faces picked lately.
        const val KEPT = 32
    }
}
