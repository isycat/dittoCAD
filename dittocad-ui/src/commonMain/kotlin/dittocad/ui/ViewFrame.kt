package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.model.document.PartId
import dittocad.viewport.SceneBody

/** How part [part] is drawn from where the view stands: placed where its joints put it, seen from [viewFrame]. */
internal fun Session.seenFromActive(part: PartId): Transform = viewFrame().inverse() after (joined().placements[part] ?: Transform.IDENTITY)

/** Where the view stands: the part opened, where it stands, or as the document is looked at whole, [PartView.frame]. */
internal fun Session.viewFrame(): Transform = view.frame ?: joined().placements[seenAs] ?: Transform.IDENTITY

/** How the part opened is drawn from where the view stands: as it is in a part; moved as it was moved, looked at whole. */
internal fun Session.ownPlaced(): Transform = view.frame?.let { seenFromActive(seenAs) } ?: Transform.IDENTITY

/** [this] drawn moved by [placed]: its volume and its mesh carried there. */
internal fun SceneBody.movedBy(placed: Transform): SceneBody = body.transformed(placed).let { moved ->
    SceneBody(id, moved, mesh.movedTo(moved, body, placed), color, faceColors, finish, faceFinishes)
}
