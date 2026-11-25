package dittocad.ui

import dittocad.model.document.Part
import dittocad.viewport.Scene

/** [kept], made as [part] is, shown for [part], its colours from [colours] along the palette, as made before. */
internal fun reshown(kept: Session.PartResult, part: Part, colours: Int): Session.PartResult {
    val painting = Painting(part, kept.evaluation, colours, Session.PALETTE)
    val scene =
        Scene(
            kept.evaluation.bodies.entries.map { (id, body) ->
                painting.sceneBody(id, body, kept.meshes.byBody.getValue(body).first)
            },
        )
    return Session.PartResult(part, kept.shared, kept.evaluation, scene, colours, kept.meshes, painting, kept.making, links = kept.links)
}
