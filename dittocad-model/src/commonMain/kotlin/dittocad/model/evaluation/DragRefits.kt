package dittocad.model.evaluation

import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.topology.Body

/** One checked recipe on the engine thread, from the first full change until release or cancellation. */
class DragRefits : PreviewRefits {
    private sealed interface State

    private data object Waiting : State

    private data object Failed : State

    private class Ready(edit: PreviewEdit, val recipe: FaceRefit) : State {
        private val feature = edit.feature
        private val from = edit.from
        private val tolerance = edit.tolerance
        private val face = (edit as? PreviewEdit.Move)?.face
        private val faces = (edit as? PreviewEdit.Draft)?.faces?.toSet()
        private val neutral = (edit as? PreviewEdit.Draft)?.neutral

        fun value(edit: PreviewEdit): Double? {
            if (edit.feature != feature || edit.from !== from || edit.tolerance != tolerance) return null
            return when (edit) {
                is PreviewEdit.Move -> edit.distance.takeIf { edit.face == face }
                is PreviewEdit.Draft -> edit.angle.takeIf { edit.faces == faces && edit.neutral == neutral }
            }
        }
    }

    private var state: State = Waiting

    internal var attempts = 0
        private set

    override fun refit(edit: PreviewEdit): Body? {
        val active = state as? Ready ?: return null
        val value = active.value(edit) ?: return null
        attempts++
        val shown = active.recipe.at(value)
        if (shown == null) state = Failed
        return shown
    }

    override fun made(edit: PreviewEdit, result: Body) {
        // Later operations on the same passing evaluation cannot replace the drag's recipe.
        if (state !== Waiting || result === edit.from) return
        val recipe = when (edit) {
            is PreviewEdit.Move -> FaceRefit.move(edit.from, result, edit.face, edit.distance, edit.tolerance)
            is PreviewEdit.Draft -> FaceRefit.draft(edit.from, result, edit.faces, edit.angle, edit.neutral, edit.tolerance)
        }
        state = if (recipe == null) Failed else Ready(edit, recipe)
    }

    override fun endGesture() {
        state = Waiting
        attempts = 0
    }
}
