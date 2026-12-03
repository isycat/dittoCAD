package dittocad.ui

import dittocad.model.document.Part
import dittocad.viewport.Scene

/** [kept], made as [part] is, shown for [part], its colours from [colours] along the palette, as made before. */
internal fun reshown(kept: Session.PartResult, part: Part, colours: Int): Session.PartResult {
    val painting = Painting(part, kept.evaluation, colours, Session.PALETTE)
    val scene =
        Scene(
            kept.evaluation.bodies.entries.map { (id, volume) ->
                painting.sceneBody(id, volume, kept.meshes.byBody.getValue(volume.solid).first)
            },
        )
    return Session.PartResult(part, kept.shared, kept.evaluation, scene, colours, kept.meshes, painting, kept.making, links = kept.links)
}
