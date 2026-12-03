// It makes the scenes drawn of solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.PartId
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.solidRead
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/** How part [part] is drawn from where the view stands: placed where its joints put it, seen from [viewFrame]. */
internal fun Session.seenFromActive(part: PartId): Transform = viewFrame().inverse() after (joined().placements[part] ?: Transform.IDENTITY)

/**
 * Where the view stands, the frame the part edited is drawn in: where the part opened stands, in a part; the world's,
 * looked at whole. The other parts never move for it: they stand where the assembly places them, and the view's frame
 * carries them as they are drawn ([Scene.afterSeen]), so a part opened or left places none of them again.
 */
fun Session.viewFrame(): Transform = if (view.inPart) joined().placements[seenAs] ?: Transform.IDENTITY else Transform.IDENTITY

/**
 * How the part opened is drawn from where the view stands: as it is in a part; moved as it was moved, looked at whole,
 * never moved by the near nothing its place undone and done again comes to (the RC buggy's opened part moved whole so
 * in the frame its result came in, 2026-11-19).
 */
internal fun Session.ownPlaced(): Transform = ownPlacedFrom(viewFrame(), joined().placements[seenAs])

/** How the part opened, standing at [place], is drawn from a view put at [frame] ([ownPlaced]). */
internal fun ownPlacedFrom(frame: Transform, place: Transform?): Transform = ownPlaced(frame, place) ?: Transform.IDENTITY

/** Where the part opened, standing at [place], is drawn from a view put at [frame]; null where it is drawn unmoved. */
private fun ownPlaced(frame: Transform, place: Transform?): Transform? =
    frame.takeIf { it != (place ?: Transform.IDENTITY) }?.let { it.inverse() after (place ?: Transform.IDENTITY) }

/** How the other parts, standing where the assembly places them, are carried to where the view at [frame] draws them. */
internal fun othersSeenFrom(frame: Transform): Transform? = frame.takeIf { it != Transform.IDENTITY }?.inverse()

/**
 * [this] drawn moved by [placed], after where it is already placed: its volume and its mesh read through the placement,
 * nothing of either laid out or copied for it.
 */
@OptIn(MeshPlacing::class)
internal fun SceneBody.movedBy(placed: Transform): SceneBody =
    SceneBody(id, body, mesh, color, faceColors, finish, faceFinishes, shown, placement?.let(placed::after) ?: placed, own)

/** Where the view stands ([viewFrame]), the part it is seen from, and the part edited, as an evaluation is asked. */
internal data class SeenFrom(val frame: Transform, val seenAs: PartId, val active: PartId)

/** Where the view stands now, as the engine places the part opened for it ([placedAhead]). */
internal fun Session.seenNow() = SeenFrom(viewFrame(), seenAs, active)

/**
 * A part's volumes made as [scene], placed where [at] puts them: among the other parts where the assembly places them
 * ([placedAmongOthers]), or as the part opened drawn from where the view stands, its [own]. [moved] of their meshes moved
 * there.
 */
internal class PlacedAhead(
    val scene: Scene,
    val at: Transform,
    val bodies: List<SceneBody>,
    val moved: Int,
    /** Whether these are the part opened's own volumes, drawn as its own, not among the others. */
    val own: Boolean = false,
    /** The first of [bodies], those of the volumes [scene] drew as found before it ([SceneBodies.leadSharedWith]), placed. */
    val lead: List<SceneBody> = emptyList(),
)

/**
 * The parts of [order], each's volumes in [parts] placed where [placements] put them ([placedAmongOthers]), on the
 * engine's thread: those placed so [before] and standing so still kept. The window, taking a large file's result in,
 * placed every part's in one frame. The part [seen] from, looked at whole from where the view stands ([ownPlaced]), is
 * placed too, as the part edited's volumes. Where [before] placed the parts as they were but those [changed], those alone
 * are placed anew.
 */
internal fun placedAhead(
    order: Collection<PartId>,
    parts: Map<PartId, Session.PartResult>,
    placements: Map<PartId, Transform>,
    seen: SeenFrom,
    before: Map<PartId, PlacedAhead>?,
    changed: Set<PartId>? = null,
): Map<PartId, PlacedAhead> {
    if (before != null && changed != null) return placedAheadAgain(changed, parts, placements, seen, before)
    val (frame, seenAs, active) = seen
    // What the window frames the parts by, and picks their volumes by, found here, off its thread: each volume's box
    // side by side, as a placed copy of a file's solid measures each of its edges anew.
    // Only the parts made anew since [before]: the others' boxes were found when they were.
    val fresh = parts.entries.filter { (part, result) -> before?.get(part)?.scene !== result.scene }.map { it.value }
    inParallel(fresh.flatMap { result -> result.unbounded().map { it.body.solidRead() } }) { it.bounds }
    fresh.forEach { it.bounds }
    val all = HashMap<PartId, PlacedAhead>(order.size * 2)
    for (part in order) {
        if (part == seenAs) continue
        val result = parts[part] ?: continue
        all[part] = placedOther(part, result, placements[part], before?.get(part)?.takeIf { it.scene === result.scene && !it.own })
    }
    // Looked at in its part, or whole from where it stands, the part opened is drawn where it is made.
    parts[active]?.let { result ->
        val at = ownPlaced(frame, placements[seenAs]) ?: return@let
        all[seenAs] = placedAgain(result, at, before?.get(seenAs)?.takeIf { it.own }) { result.painting.outsideContext(it).movedBy(at) }
    }
    return all
}

/**
 * [placedAhead] where [before] placed the parts as [parts] were but those [changed]: only those are placed anew, the
 * others' carried on, and nothing is found or looked up for them (change isolation).
 */
private fun placedAheadAgain(
    changed: Set<PartId>,
    parts: Map<PartId, Session.PartResult>,
    placements: Map<PartId, Transform>,
    seen: SeenFrom,
    before: Map<PartId, PlacedAhead>,
): Map<PartId, PlacedAhead> {
    val (frame, seenAs, active) = seen
    val fresh = changed.mapNotNull { part -> parts[part]?.takeIf { before[part]?.scene !== it.scene } }
    inParallel(fresh.flatMap { result -> result.unbounded().map { it.body.solidRead() } }) { it.bounds }
    fresh.forEach { it.bounds }
    val changes = HashMap<PartId, PlacedAhead?>()
    for (part in changed) {
        if (part == seenAs) continue
        changes[part] = parts[part]?.let { result ->
            placedOther(part, result, placements[part], before[part]?.takeIf { it.scene === result.scene && !it.own })
        }
    }
    if (active in changed || seenAs in changed) {
        changes[seenAs] = parts[active]?.let { result ->
            val at = ownPlaced(frame, placements[seenAs]) ?: return@let null
            placedAgain(result, at, before[seenAs]?.takeIf { it.own }) { result.painting.outsideContext(it).movedBy(at) }
        }
    }
    return before.edited(changes)
}

/**
 * [result]'s volumes placed by [place] where [at] puts them: as [before] placed them where it placed this scene so, else
 * those the scene draws first as found for the scene [before] placed carried on, and only those after them placed anew.
 */
private fun placedAgain(result: Session.PartResult, at: Transform, before: PlacedAhead?, place: (SceneBody) -> SceneBody): PlacedAhead {
    val was = before?.takeIf { it.at == at }
    if (was != null && was.scene === result.scene) return was
    // The volumes an edit left as they were, drawn first as found before, stand where they were placed for the
    // scene before: only those after them are placed anew.
    val own = result.scene.own
    val shared = was?.let { result.scene.found.sharedWith(it.scene.found) }
    val count = shared?.count ?: 0
    val kept = when {
        count == 0 -> own.subList(0, 0).map(place)
        was?.lead?.size == count -> was.lead
        else -> was?.bodies?.subList(0, count)?.toList().orEmpty()
    }
    // Those an edit made anew in their places are placed anew in them: no other.
    val lead =
        shared?.differing?.takeIf { it.isNotEmpty() }?.let { places -> patchedList(kept, places.associateWith { place(own[it]) }) } ?: kept
    val after = own.subList(lead.size, own.size).map(place)
    return PlacedAhead(result.scene, at, if (lead.isEmpty()) after else JoinedList(lead, after), after.size, own = true, lead = lead)
}

/**
 * Part [part]'s volumes made as [result], placed among the others where [placement] puts it, wherever the view stands. A
 * part made and standing as it [was] is placed as it was: nothing of it worked out again, as every part of a large file
 * was at each step of an edit of one (the RC buggy's 642, 2026-11-20), and at each part opened or left (PERF-67).
 */
private fun placedOther(part: PartId, result: Session.PartResult, placement: Transform?, was: PlacedAhead?): PlacedAhead {
    val at = placement ?: Transform.IDENTITY
    if (was != null && was.at == at) return was
    var moved = 0
    return PlacedAhead(result.scene, at, placedAmongOthers(part, result, at) { moved++ }, moved)
}

/** Part [part]'s volumes placed by the last evaluation of [scene] where [at] puts them, if it placed them so; null else. */
internal fun Session.placedAhead(part: PartId, scene: Scene, at: Transform, own: Boolean = false): PlacedAhead? =
    placedAhead[part]?.takeIf { it.scene === scene && it.at == at && it.own == own }

/**
 * Calls [take] on the window with [result] placed for where the view stands now: at once where the engine placed it with
 * the evaluation from where the view stands still, else placed again behind the window first, so the window never places
 * every part's volumes itself (the RC buggy's 642, 74 MB in one frame as it opened, the view put elsewhere meanwhile).
 */
internal fun Session.placedForNow(result: Evaluated, take: (Evaluated) -> Unit) {
    val seen = seenNow()
    if (result.framing?.first == seen || !evaluations.hasBesides) return take(result)
    evaluations.runAside({ result.placedFrom(seen, result) }) { placed -> placedForNow(placed, take) }
}
