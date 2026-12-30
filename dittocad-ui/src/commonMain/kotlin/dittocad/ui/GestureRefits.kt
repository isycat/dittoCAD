package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRefits
import dittocad.model.evaluation.linksAcrossParts

// Engine only. A drawing or a link into another part needs a full result to read.
internal class GestureRefits(private val provider: PreviewRefits) : PreviewRefits {
    private var drag: Int? = null
    private var available = false

    fun begin(current: Int?, document: Document, full: Boolean) {
        if (drag != null && drag != current) endGesture()
        drag = current
        available = current != null && !full && !document.linksAcrossParts
    }

    override val activeDrag: DragRefits? get() = if (available) provider.activeDrag else null

    override fun refit(edit: PreviewEdit): Body? = if (available) provider.refit(edit) else null

    override fun made(edit: PreviewEdit, result: Body) {
        if (available) provider.made(edit, result)
    }

    override fun endGesture() {
        provider.endGesture()
        available = false
        drag = null
    }
}
