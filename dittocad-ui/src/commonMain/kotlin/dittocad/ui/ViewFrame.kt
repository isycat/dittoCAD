package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.model.document.PartId
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/** How part [part] is drawn from where the view stands: placed where its joints put it, seen from [viewFrame]. */
internal fun Session.seenFromActive(part: PartId): Transform = viewFrame().inverse() after (joined().placements[part] ?: Transform.IDENTITY)

/** Where the view stands: the part opened, where it stands, or as the document is looked at whole, [PartView.frame]. */
fun Session.viewFrame(): Transform = view.frame ?: joined().placements[seenAs] ?: Transform.IDENTITY

/** How the part opened is drawn from where the view stands: as it is in a part; moved as it was moved, looked at whole. */
internal fun Session.ownPlaced(): Transform = view.frame?.let { seenFromActive(seenAs) } ?: Transform.IDENTITY

/** [this] drawn moved by [placed]: its volume and its mesh carried there. */
internal fun SceneBody.movedBy(placed: Transform): SceneBody = body.transformed(placed).let { moved ->
    SceneBody(id, moved, mesh.movedTo(moved, body, placed), color, faceColors, finish, faceFinishes)
}

/**
 * A part's volumes made as [scene], placed where [at] puts them among the other parts ([placedAmongOthers]), [moved] of
 * their meshes moved there.
 */
internal class PlacedAhead(val scene: Scene, val at: Transform, val bodies: List<SceneBody>, val moved: Int)

/**
 * The parts of [order] other than the one [seen] from, each's volumes in [parts] placed as the window draws them from
 * where the view stood ([seenFromActive], [placedAmongOthers]) by [placements], on the engine's thread: those placed so
 * [before] and standing so still kept. The window, taking a large file's result in, placed every part's in one frame.
 */
internal fun placedAhead(
    order: List<PartId>,
    parts: Map<PartId, Session.PartResult>,
    placements: Map<PartId, Transform>,
    seen: Pair<Transform?, PartId>,
    before: Map<PartId, PlacedAhead>?,
): Map<PartId, PlacedAhead> {
    val (frame, seenAs) = seen
    val from = (frame ?: placements[seenAs] ?: Transform.IDENTITY).inverse()
    return order.filter { it != seenAs }.mapNotNull { part ->
        val result = parts[part] ?: return@mapNotNull null
        val at = from after (placements[part] ?: Transform.IDENTITY)
        val kept = before?.get(part)?.takeIf { it.scene === result.scene && it.at == at }
        part to (
            kept ?: run {
                var moved = 0
                PlacedAhead(result.scene, at, placedAmongOthers(part, result, at) { moved++ }, moved)
            }
            )
    }.toMap()
}

/** Part [part]'s volumes placed by the last evaluation of [scene] where [at] puts them, if it placed them so; null else. */
internal fun Session.placedAhead(part: PartId, scene: Scene, at: Transform): PlacedAhead? =
    placedAhead[part]?.takeIf { it.scene === scene && it.at == at }
