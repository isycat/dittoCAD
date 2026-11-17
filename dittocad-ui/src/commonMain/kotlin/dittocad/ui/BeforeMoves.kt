package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.bodyBeforeFaceMove

/**
 * The bodies as they stood before the face moves the handles show, the last [KEPT] kept for the part and evaluation
 * they were found in: finding one orders the whole part, which a turning frame used to do for each picked face's handle
 * (motor encoder, a face picked: about 45 KB a frame, BenchFrameProbe 2026-11-17). Asked on the window's thread only.
 */
internal class BeforeMoves {
    private class Kept(
        val evaluation: Evaluation,
        val part: Part,
        val face: FaceName,
        val on: BodyId,
        val moving: FeatureId?,
        val body: Body?,
    ) {
        fun isFor(evaluation: Evaluation, part: Part, face: FaceName, on: BodyId, moving: FeatureId?) =
            this.evaluation === evaluation && this.part === part && same(face, on, moving)

        private fun same(face: FaceName, on: BodyId, moving: FeatureId?) = this.face == face && this.on == on && this.moving == moving
    }

    private val kept = arrayOfNulls<Kept>(KEPT)
    private var next = 0

    /** How many times one was found, over the session's life: what asking costs, counted. */
    var found = 0
        private set

    fun of(evaluation: Evaluation, part: Part, face: FaceName, on: BodyId, moving: FeatureId?): Body? {
        for (answer in kept) if (answer != null && answer.isFor(evaluation, part, face, on, moving)) return answer.body
        found++
        return evaluation.bodyBeforeFaceMove(part, face, on, moving).also {
            kept[next++ % KEPT] =
                Kept(evaluation, part, face, on, moving, it)
        }
    }

    private companion object {
        const val KEPT = 8
    }
}
