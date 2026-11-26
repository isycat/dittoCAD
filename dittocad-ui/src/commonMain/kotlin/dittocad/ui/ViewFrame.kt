package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.model.document.PartId
import dittocad.model.evaluation.edited
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.concurrent.Volatile

/** How part [part] is drawn from where the view stands: placed where its joints put it, seen from [viewFrame]. */
internal fun Session.seenFromActive(part: PartId): Transform = viewFrame().inverse() after (joined().placements[part] ?: Transform.IDENTITY)

/** Where the view stands: the part opened, where it stands, or as the document is looked at whole, [PartView.frame]. */
fun Session.viewFrame(): Transform = view.frame ?: joined().placements[seenAs] ?: Transform.IDENTITY

/**
 * How the part opened is drawn from where the view stands: as it is in a part; moved as it was moved, looked at whole,
 * and as it is while it stands where the view was put, never moved by the near nothing its place undone and done again
 * comes to (the RC buggy's opened part moved whole so in the frame its result came in, 2026-11-19).
 */
internal fun Session.ownPlaced(): Transform = ownPlacedFrom(view.frame, joined().placements[seenAs])

/** How the part opened, standing at [place], is drawn from a view put at [frame] ([ownPlaced]). */
internal fun ownPlacedFrom(frame: Transform?, place: Transform?): Transform = ownPlaced(frame, place) ?: Transform.IDENTITY

/** Where the part opened, standing at [place], is drawn from a view put at [frame]; null where it is drawn unmoved. */
private fun ownPlaced(frame: Transform?, place: Transform?): Transform? =
    frame?.takeIf { it != (place ?: Transform.IDENTITY) }?.let { it.inverse() after (place ?: Transform.IDENTITY) }

/** [this] drawn moved by [placed]: its volume and its mesh carried there. */
internal fun SceneBody.movedBy(placed: Transform): SceneBody = body.transformed(placed).let { moved ->
    SceneBody(id, moved, mesh.movedTo(moved, body, placed), color, faceColors, finish, faceFinishes, shown)
}

/** Where the view stands ([PartView.frame]), the part it is seen from, and the part edited, as an evaluation is asked. */
internal data class SeenFrom(val frame: Transform?, val seenAs: PartId, val active: PartId)

/** Where the view stands now, as the engine places the parts for it ([placedAhead]). */
internal fun Session.seenNow() = SeenFrom(view.frame, seenAs, active)

/**
 * A part's volumes made as [scene], placed where [at] puts them among the other parts ([placedAmongOthers]), [moved] of
 * their meshes moved there.
 */
internal class PlacedAhead(
    val scene: Scene,
    val at: Transform,
    val bodies: List<SceneBody>,
    val moved: Int,
    /** Where the view was put back from and where the part stood, that [at] was found from; null where not kept. */
    val from: Transform? = null,
    val placement: Transform? = null,
    /** The first of [bodies], those of the volumes [scene] drew as found before it ([SceneBodies.leadSharedWith]), placed. */
    val lead: List<SceneBody> = emptyList(),
)

/**
 * The parts of [order], each's volumes in [parts] placed as the window draws them from where the view stood
 * ([seenFromActive], [placedAmongOthers]) by [placements], on the engine's thread: those placed so [before] and
 * standing so still kept. The window, taking a large file's result in, placed every part's in one frame. The part [seen]
 * from, looked at whole from where the view was put ([ownPlaced]), is placed too, as the part edited's volumes. Where
 * [before] placed the parts as they were, seen and standing so, but those [changed], those alone are placed anew.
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
    val from = (frame ?: placements[seenAs] ?: Transform.IDENTITY).inverse()
    // What the window frames the parts by, and picks their volumes by, found here, off its thread: each volume's box
    // side by side, as a placed copy of a file's solid measures each of its edges anew.
    // Only the parts made anew since [before]: the others' boxes were found when they were.
    val fresh = parts.entries.filter { (part, result) -> before?.get(part)?.scene !== result.scene }.map { it.value }
    inParallel(fresh.flatMap { result -> result.unbounded().map { it.body } }) { it.bounds }
    fresh.forEach { it.bounds }
    val all = HashMap<PartId, PlacedAhead>(order.size * 2)
    for (part in order) {
        if (part == seenAs) continue
        val result = parts[part] ?: continue
        all[part] = placedOther(part, result, placements[part], from, before?.get(part)?.takeIf { it.scene === result.scene })
    }
    // Looked at in its part, or whole from where it stands, the part opened is drawn where it is made.
    parts[active]?.let { result ->
        val at = ownPlaced(frame, placements[seenAs]) ?: return@let
        all[seenAs] = placedAgain(result, at, before?.get(seenAs)) { result.painting.outsideContext(it).movedBy(at) }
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
    val from = (frame ?: placements[seenAs] ?: Transform.IDENTITY).inverse()
    val fresh = changed.mapNotNull { part -> parts[part]?.takeIf { before[part]?.scene !== it.scene } }
    inParallel(fresh.flatMap { result -> result.unbounded().map { it.body } }) { it.bounds }
    fresh.forEach { it.bounds }
    val changes = HashMap<PartId, PlacedAhead?>()
    for (part in changed) {
        if (part == seenAs) continue
        changes[part] = parts[part]?.let { result ->
            placedOther(part, result, placements[part], from, before[part]?.takeIf { it.scene === result.scene })
        }
    }
    if (active in changed || seenAs in changed) {
        changes[seenAs] = parts[active]?.let { result ->
            val at = ownPlaced(frame, placements[seenAs]) ?: return@let null
            placedAgain(result, at, before[seenAs]) { result.painting.outsideContext(it).movedBy(at) }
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
    return PlacedAhead(result.scene, at, if (lead.isEmpty()) after else JoinedList(lead, after), after.size, lead = lead)
}

/**
 * Part [part]'s volumes made as [result], placed among the others where [placement] puts it seen [from] where the view
 * was put back from. A part made and standing as it [was], the view put back from where it was, is placed as it was:
 * nothing of it worked out again, as every part of a large file was at each step of an edit of one (the RC buggy's 642,
 * 2026-11-20).
 */
private fun placedOther(part: PartId, result: Session.PartResult, placement: Transform?, from: Transform, was: PlacedAhead?): PlacedAhead {
    if (was != null && was.from == from && was.placement == placement) return was
    val at = from after (placement ?: Transform.IDENTITY)
    if (was != null && was.at == at) return PlacedAhead(was.scene, at, was.bodies, was.moved, from, placement)
    var moved = 0
    return PlacedAhead(result.scene, at, placedAmongOthers(part, result, at) { moved++ }, moved, from, placement)
}

/** Part [part]'s volumes placed by the last evaluation of [scene] where [at] puts them, if it placed them so; null else. */
internal fun Session.placedAhead(part: PartId, scene: Scene, at: Transform): PlacedAhead? =
    placedAhead[part]?.takeIf { it.scene === scene && it.at == at }

/**
 * Places the other parts' volumes as the view [seen] from draws them, behind the window, and calls [done] on the
 * window once they are, with the evaluation that is the latest then; false where nothing runs beside the engine, and
 * the window places them as it draws them. A later placing stands for this one: where it is asked before this one is
 * worked out, this one is not, and its [done] is never called.
 */
internal fun Session.placeAside(seen: SeenFrom, done: () -> Unit): Boolean {
    if (!evaluations.hasBesides) return false
    val from = evaluated
    val asked = ++placingsAside.asked
    val latest = { placingsAside.asked == asked }
    evaluations.runAside({ if (latest()) from.placedFrom(seen, from).also { placingsAside.made++ } else from }) { placed ->
        if (!latest()) return@runAside
        if (evaluated === from) evaluated = placed
        // A later evaluation came meanwhile, placed from where the view stood: placed again from it.
        if (evaluated === placed || !placeAside(seen, done)) done()
    }
    return true
}

/**
 * How many times the other parts were asked to be placed behind the window for where the view is to stand
 * ([placeAside]), asked on the window's thread, and how many of those were worked out: the latest only.
 */
internal class PlacingsAside {
    @Volatile
    var asked = 0

    @Volatile
    var made = 0
}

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
