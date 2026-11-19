package dittocad.model.evaluation

import dittocad.kernel.construct.PlaneSplit
import dittocad.kernel.construct.Splits
import dittocad.kernel.construct.pieces
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Cutting
import dittocad.model.document.FeatureId
import dittocad.model.document.Keep
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope

/** A side of a cutting plane: behind it, against its normal, or in front of it, along its normal. */
enum class Side(val word: String) {
    BEHIND("behind"),
    IN_FRONT("in front"),
}

/**
 * How a body was derived from another: [by] split body [from] and this is one of the pieces it left, on [side] of a
 * cutting plane, or of all [from] came apart into where [side] is null, the [index]th of [count] there, counted from 1.
 * Edits of [from] reach it, since [by] splits [from] again each evaluation; edits of its own act on it alone, after [by].
 */
data class Derivation(val from: BodyId, val by: FeatureId, val side: Side?, val index: Int, val count: Int)

/**
 * What a cutting plane did: the pieces it made, the bodies it split, how each piece was derived, and its targets; and
 * [missed], those its targets name that lie wholly on one side of it, left whole.
 */
internal class Forked(
    val pieces: Map<BodyId, Body>,
    val split: List<BodyId>,
    val derived: Map<BodyId, Derivation>,
    val targets: TargetResolution,
    val missed: List<BodyId> = emptyList(),
)

/**
 * Splits [bodies] with the cutting plane [feature], lying in [frame], as [cutting] says: each body it crosses, or that
 * its targets force in, gives way to the pieces on the sides it keeps, each a body of its own, or each side's pieces one
 * body where they are not kept apart. A piece's faces on the plane are named after the plane, `F7.cut`.
 */
internal fun splitting(
    feature: FeatureId,
    frame: Frame,
    cutting: Cutting,
    bodies: Map<BodyId, Body>,
    tolerance: Tolerance,
): Outcome<Forked> {
    val pieces = LinkedHashMap<BodyId, Body>()
    val derived = LinkedHashMap<BodyId, Derivation>()
    val decisions = ArrayList<TargetDecision>()
    val missed = ArrayList<BodyId>()
    val met = bodies.having("crossed by ${feature.value}", meeting(feature, cutting, frame, tolerance))
    for (id in met.keys.sorted()) {
        val body = met.getValue(id)
        val reason = reasonFor(id, body, cutting.targets, frame, tolerance)
        val split = if (reason?.included == false) {
            null
        } else {
            when (val outcome = Splits.byPlane(body, frame.origin, frame.z, feature.value, tolerance)) {
                is Outcome.Done -> outcome.value
                is Outcome.Failed -> return outcome
            }
        }
        // A plane whose box straddles a body may still pass it by, as beside a ring's hole: it splits nothing there. One
        // its targets name that it passes by is left whole too, and said to be missed.
        val passes = onOneSide(split)
        if (passes) reason?.let { missed += id }
        decisions += TargetDecision(id, reason ?: if (passes) TargetReason.APART else TargetReason.CROSSES)
        if (split == null || passes) continue
        kept(split, cutting).forEach { (side, onSide) ->
            val grouped = if (cutting.separate) inOrder(onSide) else listOf(onSide.reduce(::together))
            grouped.forEachIndexed { index, piece ->
                val pieceId = pieceId(feature, id, side, index + 1)
                pieces[pieceId] = piece
                derived[pieceId] = Derivation(id, feature, side, index + 1, grouped.size)
            }
        }
    }
    val targets = TargetResolution(decisions.filter { it.reason.recorded })
    return Outcome.Done(Forked(pieces, targets.targets - missed.toSet(), derived, targets, missed))
}

/** Whether [split] left everything on one side of its plane: the plane passed the body by. */
private fun onOneSide(split: PlaneSplit?) = split != null && (split.rear.isEmpty() || split.front.isEmpty())

/**
 * Whether the cutting plane [feature] in [frame] has anything to do with a body, as [cutting]'s targets and where
 * the body lies decide: of a body it passes by, only that it still does is noted, so it may change, and others come, as
 * long as none comes to cross the plane, and the plane is not made again for an edit of a volume apart from it.
 */
private fun meeting(feature: FeatureId, cutting: Cutting, frame: Frame, tolerance: Tolerance): (BodyId, Body) -> Boolean = { id, body ->
    id.creator != feature &&
        reasonFor(id, body, cutting.targets, frame, tolerance).let { it == null || it.included || it == TargetReason.EXCLUDED }
}

/** Why body [id] is or is not split, where its targets or its place decide that; null where splitting it tells. */
private fun reasonFor(id: BodyId, body: Body, scope: TargetScope, frame: Frame, tolerance: Tolerance): TargetReason? = when {
    id in scope.exclude -> TargetReason.EXCLUDED
    scope.mode == TargetMode.LISTED -> if (id in scope.include) TargetReason.LISTED else TargetReason.NOT_LISTED
    id in scope.include -> TargetReason.FORCED_IN
    !crosses(body, frame, tolerance) -> TargetReason.APART
    else -> null
}

/**
 * The body piece [index] of the pieces [by] leaves of [from] on [side] is, `F7/F1@behind.1`, or of all [from] came apart
 * into where [side] is null, `F3/F3@piece.2`.
 */
fun pieceId(by: FeatureId, from: BodyId, side: Side?, index: Int): BodyId = BodyId.of(
    by,
    "${from.value}@${when (side) {
        Side.BEHIND -> "behind"
        Side.IN_FRONT -> "in-front"
        null -> APART
    }}.$index",
)

/**
 * [bodies], what feature [by] left, with each that came apart into pieces that do not touch given way to its pieces,
 * in order, each a derived body of its own; with how each piece was derived. A body in no more pieces than it stood in
 * before [by], as [stoodIn] says by its id, stays as it is.
 */
internal fun apart(
    by: FeatureId,
    bodies: Map<BodyId, Body>,
    tolerance: Tolerance,
    stoodIn: (BodyId) -> Int = { 1 },
): Pair<Map<BodyId, Body>, Map<BodyId, Derivation>> {
    val kept = LinkedHashMap<BodyId, Body>()
    val derived = LinkedHashMap<BodyId, Derivation>()
    bodies.forEach { (id, body) ->
        val pieces = inOrder(body.pieces(tolerance))
        if (pieces.size <= 1 || pieces.size <= stoodIn(id)) {
            kept[id] = body
        } else {
            pieces.forEachIndexed { index, piece ->
                val pieceId = pieceId(by, id, null, index + 1)
                kept[pieceId] = piece
                derived[pieceId] = Derivation(id, by, null, index + 1, pieces.size)
            }
        }
    }
    return kept to derived
}

/** What a piece of a body that came apart is called in its id, where no side of a plane names it. */
internal const val APART = "piece"

/** The sides [cutting] keeps of [split], each with its pieces, in order: behind, then in front. */
private fun kept(split: PlaneSplit, cutting: Cutting): List<Pair<Side, List<Body>>> = listOfNotNull(
    (Side.BEHIND to split.rear).takeIf { cutting.keep != Keep.IN_FRONT },
    (Side.IN_FRONT to split.front).takeIf { cutting.keep != Keep.BEHIND },
).filter { it.second.isNotEmpty() }

/** Pieces that came apart, kept as one body: their faces together, since they share none. */
private fun together(first: Body, second: Body): Body = Body(first.faces + second.faces)

/** Whether the corners of [body]'s box lie on both sides of the plane in [frame], each farther from it than [tolerance]. */
private fun crosses(body: Body, frame: Frame, tolerance: Tolerance): Boolean {
    val box = body.bounds
    val heights = listOf(box.min.x, box.max.x).flatMap { x ->
        listOf(box.min.y, box.max.y).flatMap { y -> listOf(box.min.z, box.max.z).map { z -> (Vec3(x, y, z) - frame.origin) dot frame.z } }
    }
    return heights.any { it > tolerance.linear } && heights.any { it < -tolerance.linear }
}

/**
 * [pieces] in the order of their centres along x, then y, then z, so a piece keeps its place, and its id, among the
 * others as edits move them.
 */
private fun inOrder(pieces: List<Body>): List<Body> =
    pieces.sortedWith(compareBy({ it.bounds.center.x }, { it.bounds.center.y }, { it.bounds.center.z }))
