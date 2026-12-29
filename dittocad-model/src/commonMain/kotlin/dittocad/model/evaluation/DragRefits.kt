package dittocad.model.evaluation

import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DragRefit
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.topology.Body

/** One drag keeps at most one earlier result or a checked recipe on the engine thread. */
class DragRefits : PreviewRefits {
    private sealed interface State

    private data object Waiting : State

    private data object Failed : State

    private sealed class Tracking(edit: PreviewEdit) : State {
        private val feature = edit.feature
        val from = edit.from
        private val tolerance = edit.tolerance
        private val face = (edit as? PreviewEdit.Move)?.face
        private val shifted = (edit as? PreviewEdit.Shift)?.face
        private val faces = (edit as? PreviewEdit.Draft)?.faces?.toSet()
        private val neutral = (edit as? PreviewEdit.Draft)?.neutral
        private val edge = (edit as? PreviewEdit.Fillet)?.edge
        private val name = (edit as? PreviewEdit.Fillet)?.name

        fun value(edit: PreviewEdit): Double? = distance(edit)?.takeIf { edit.from === from }

        fun distance(edit: PreviewEdit): Double? {
            if (edit.feature != feature || edit.tolerance != tolerance) return null
            return when (edit) {
                is PreviewEdit.Fillet -> edit.radius.takeIf { edit.edge === edge && edit.name == name }
                is PreviewEdit.Move -> edit.distance.takeIf { edit.face == face }
                is PreviewEdit.Shift -> edit.distance.takeIf { edit.face == shifted }
                is PreviewEdit.Draft -> edit.angle.takeIf { edit.faces == faces && edit.neutral == neutral }
            }
        }
    }

    private class First(edit: PreviewEdit, val recipe: DragRefit) : Tracking(edit) {
        val initial = value(edit)
    }

    private class Ready(edit: PreviewEdit, val recipe: DragRefit) : Tracking(edit)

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
        if (result === edit.from) return
        state = when (val active = state) {
            Waiting -> start(edit, result)
            Failed -> Failed
            is Tracking -> active.confirm(edit, result)
        }
    }

    private fun Tracking.confirm(edit: PreviewEdit, result: Body): State {
        val value = distance(edit) ?: return this
        return when {
            edit.from !== from -> start(edit, result)
            this !is First || value == initial -> this
            else -> {
                attempts++
                if (recipe.agrees(value, result)) Ready(edit, recipe) else Failed
            }
        }
    }

    private fun start(edit: PreviewEdit, result: Body): State {
        val recipe = when (edit) {
            is PreviewEdit.Fillet -> if (Booleans.runs == edit.runsBefore) {
                null
            } else {
                FilletRefit(edit.edge, edit.name).prepare(edit.from, result, edit.radius, edit.tolerance)
            }
            is PreviewEdit.Move -> FaceRefit.move(edit.from, result, edit.face, edit.distance, edit.tolerance)
            is PreviewEdit.Shift -> FaceRefit.shift(edit.from, result, edit.face, edit.distance, edit.tolerance)
            is PreviewEdit.Draft -> FaceRefit.draft(edit.from, result, edit.faces, edit.angle, edit.neutral, edit.tolerance)
        }
        return if (recipe == null) Failed else First(edit, recipe)
    }

    override fun endGesture() {
        state = Waiting
        attempts = 0
    }
}
