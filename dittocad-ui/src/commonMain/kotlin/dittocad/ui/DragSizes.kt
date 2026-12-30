package dittocad.ui

import dittocad.viewport.Annotation
import dittocad.viewport.Camera

/**
 * The size a held handle sets, drawn as every dimension is, from where it is measured to the face as it moves; none
 * where the feature itself is selected, or the size is among those [shown], which already show it.
 */
internal fun dragSize(session: Session, shown: List<DrivenSize>, camera: Camera = session.view.camera): List<Annotation> {
    val held = session.view.dragging ?: return emptyList()
    // The move handle's square moves two coordinates, its origin point three: each shows. A size already shown, as a
    // picked round face's radius, follows the drag itself and is never drawn twice (regression case 583).
    return held.all.filter { drag -> shown.none { it.label == sizeLabelOf(drag.handle) } }.flatMap { dragSize(session, it, camera) }
}

private fun dragSize(session: Session, drag: LiveDrag, camera: Camera): List<Annotation> {
    // A scale is no distance: the heads-up place says it.
    if (drag.handle.scales) return emptyList()
    // An origin is none of a feature's sizes: its coordinate shows while it moves, wherever the selection is.
    if (session.view.selection is Selection.Feature && drag.handle.gizmoAxis == null) return emptyList()
    val text = drag.handle.parameter?.let { "$it = ${sizeText(drag.handle, drag.length)}" } ?: sizeText(drag.handle, drag.length)
    if (drag.handle.axis != null) return listOf(Annotation.Radius(drag.base, drag.end, text))
    val across = (camera.facing cross drag.handle.direction).takeIf { it.length > 0.0 }?.normalized()
    return listOf(Annotation.Span(drag.base, drag.end, across, text))
}

/**
 * Whether a picked face's own [size] is drawn already among the [driven] sizes, to be edited there: the same span, the
 * same radius (report 583), or, on a face a blend made, what its size
 * stands for.
 */
internal fun drawnDriven(size: Annotation, driven: List<DrivenSize>, blended: Boolean): Boolean = driven.any {
    it.annotation == size ||
        (size is Annotation.Span && sameSize(it.annotation, size)) ||
        (size is Annotation.Radius && sameRadius(it.annotation, size)) ||
        (blended && standsFor(it.annotation, size))
}
