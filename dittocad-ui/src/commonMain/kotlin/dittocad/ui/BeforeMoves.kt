package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.BeforeFaceMove
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.beforeFaceMove

/**
 * The bodies as they stood before the face moves the handles show, the last [KEPT] questions kept with their answers:
 * finding one orders the whole part, which a turning frame used to do for each picked face's handle (motor encoder, a
 * face picked: about 45 KB a frame, BenchFrameProbe 2026-11-17), and each step of a drag for the face dragged. Asked
 * again of the evaluation it was found in, the answer is the one kept; asked of a later one in the same order, as each
 * step of a drag gives, it is carried on ([beforeFaceMove]) and the part is not gone through. Asked on the window's
 * thread only.
 */
internal class BeforeMoves {
    /** What is asked: [face] of [on] before [moving], or before a new move of it made at [level]. */
    data class Asked(val face: FaceName, val on: BodyId, val moving: FeatureId?, val level: ElementId?)

    private class Kept(val asked: Asked, val found: BeforeFaceMove)

    private val kept = arrayOfNulls<Kept>(KEPT)
    private var next = 0

    /** How many times one was found by going through the part, over the session's life: what asking costs, counted. */
    var found = 0
        private set

    fun of(evaluation: Evaluation, part: Part, asked: Asked): Body? {
        val at = kept.indexOfFirst { it?.asked == asked }
        val earlier = kept.getOrNull(at)?.found
        if (earlier?.isOf(evaluation) == true) return earlier.body
        val now = evaluation.beforeFaceMove(part, asked.face, asked.on, asked.moving, asked.level, earlier)
        if (!now.carried) found++
        kept[if (at >= 0) at else next++ % KEPT] = Kept(asked, now)
        return now.body
    }

    private companion object {
        const val KEPT = 8
    }
}
