package dittocad.model.evaluation

import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DragRefit
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.topology.Body
import dittocad.model.document.FeatureId

private val PreviewEdit.Fillet.singleEdge: Boolean get() = edges.size == 1 && !chain

/** A fillet adds faces even when a direct sweep makes it in full. */
class DragRefits private constructor(private val proofs: RefitProofs) : PreviewRefits by proofs {
    constructor() : this(RefitProofs())

    override val activeDrag: DragRefits get() = this

    private val volumes = PreviewBodies()
    private var directFillet: FeatureId? = null

    /** The volumes examined to resolve a fillet after the first step of this gesture. */
    val volumesExamined: Int get() = volumes.examined

    internal fun volumesFor(feature: FeatureId): PreviewBodies? = volumes.takeIf { tracksFillet(feature) }

    internal fun tracksFillet(feature: FeatureId) = feature == directFillet || proofs.tracksFillet(feature)

    internal val starts get() = proofs.starts
    internal val attempts get() = proofs.attempts

    override fun made(edit: PreviewEdit, result: Body) {
        val needed = when {
            edit !is PreviewEdit.Fillet -> edit.work.warrantsProof(edit.from, result)
            edit.singleEdge -> Booleans.runs != edit.runsBefore
            else -> edit.work.rebuiltOrTraced()
        }
        if (needed) {
            proofs.made(edit, result)
        } else {
            if (edit is PreviewEdit.Fillet) directFillet = edit.feature
            proofs.skipped(edit)
        }
    }

    override fun endGesture() {
        directFillet = null
        volumes.clear()
        proofs.endGesture()
    }
}

/** One drag keeps at most one earlier result or a checked recipe on the engine thread. */
internal class RefitProofs : PreviewRefits {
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
        val fillet = edit as? PreviewEdit.Fillet

        fun value(edit: PreviewEdit): Double? = distance(edit)?.takeIf { edit.from === from }

        fun distance(edit: PreviewEdit): Double? {
            if (edit.feature != feature || edit.tolerance != tolerance) return null
            return when (edit) {
                is PreviewEdit.Fillet -> edit.radius.takeIf { fillet?.samePick(edit) == true }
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

    var starts = 0
        private set

    var attempts = 0
        private set

    fun tracksFillet(feature: FeatureId) = (state as? Tracking)?.fillet?.feature == feature

    override fun refit(edit: PreviewEdit): Body? = when (val active = state) {
        is First -> if (edit is PreviewEdit.Draft) active.second(edit) else null
        is Ready -> active.show(edit)
        Waiting, Failed -> null
    }

    // A draft that cannot prove the return to its first angle still gets the ordinary full comparison.
    private fun First.second(edit: PreviewEdit.Draft): Body? {
        val angle = value(edit)?.takeUnless { it == initial } ?: return null
        val shown = (recipe as? FaceRefit)?.second(angle) ?: return null
        attempts++
        state = Ready(edit, recipe)
        return shown
    }

    private fun Ready.show(edit: PreviewEdit): Body? {
        val next = value(edit) ?: return null
        attempts++
        val shown = recipe.at(next)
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

    fun skipped(edit: PreviewEdit) {
        val active = state as? Tracking ?: return
        if (active.distance(edit) != null) state = Waiting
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
        starts++
        val recipe = when (edit) {
            is PreviewEdit.Fillet -> edit.recipe(result)
            is PreviewEdit.Move -> FaceRefit.move(edit.from, result, edit.face, edit.distance, edit.tolerance)
            is PreviewEdit.Shift -> FaceRefit.shift(edit.from, result, edit.face, edit.distance, edit.tolerance)
            is PreviewEdit.Draft -> FaceRefit.draft(edit.from, result, edit.faces, edit.angle, edit.neutral, edit.tolerance)
        }
        return if (recipe == null) Failed else First(edit, recipe)
    }

    private fun PreviewEdit.Fillet.recipe(result: Body): DragRefit? {
        val noCut = Booleans.runs == runsBefore
        if (noCut && singleEdge) return null
        return FilletRefit(edges, name, chain, resized).prepare(from, result, radius, tolerance, requireChain = noCut)
    }

    override fun endGesture() {
        state = Waiting
        starts = 0
        attempts = 0
    }
}
