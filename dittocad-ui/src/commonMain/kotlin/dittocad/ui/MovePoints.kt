package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.TurnAxis

/** The open move tool's placement's arrows, as they stand now, for aiming at a place on the model and bringing them there. */
internal fun Session.toolArrows(): List<Handle> = view.tool?.placing?.let(part::featureOrNull)?.let { maker ->
    maker.placement?.let { carryHandlesOf(it, evaluation.parameters.inScope, evaluation.offsetOf(maker.element)) }
}.orEmpty()

/**
 * Stands the open move tool's handle at [point], where it was clicked on the model, nothing moved: the placement's pivot
 * goes where the handle then stands before it is carried. Turning about X, Y or Z through the pivot, the move is
 * carried back as far as the turn about the new pivot would take what it places away.
 */
internal fun Session.pivotTo(point: Vec3) {
    val id = view.tool?.placing ?: return
    val move = part.featureOrNull(id) ?: return
    val definition = move.placement ?: return
    val values = evaluation.parameters.inScope
    val (pivot, by) = listOf(definition.pivot, definition.by).map { xyz ->
        xyz.map { lengthOf(it, values) ?: return }.let { Vec3(it[0], it[1], it[2]) }
    }
    val angle = quantityOf(definition.angle, values, Dimension.ANGLE)?.value ?: return
    val turn = (definition.about as? TurnAxis.Principal)?.let { Transform.rotation(AXIS_DIRECTIONS[it.axis.ordinal], angle) }
        ?: Transform.IDENTITY
    // The turn about the new pivot and the carry after it together place what moves as the old ones did.
    val handle = point - evaluation.offsetOf(move.element)
    val moved = pivot - turn.inverse().direction(pivot + by - handle)
    val carried = handle - moved
    dragTo(
        id,
        listOf(moved, carried).zip(listOf(Target::Pivot, Target::Carry)).flatMap { (at, target) ->
            listOf(at.x, at.y, at.z).mapIndexed { axis, length -> Change(target(axis), startingSize(length)) }
        },
    )
}

/**
 * Moves what the open move tool moves so that [from] lands on [to], a snap action: the handle first stands at [from],
 * nothing moved, then is brought to [to]. A link to [to] is offered, as after any snap, only where [from] is on what
 * moves ([fromMoved]): a point elsewhere moves nothing that could stay on [to] (owner, 2026-11-16). Opened by the move
 * handle of something placed by its own origin, the tool places it.
 */
internal fun Session.pointToPoint(from: Vec3, to: SnapTarget, fromMoved: Boolean) {
    val open = view.tool ?: return
    val id = open.placing ?: placementOf(open.bodies)?.also { open.placing = it } ?: return
    pivotTo(from)
    val arrows = toolArrows()
    dragTo(id, arrows.flatMap { it.drag(it.lengthReaching(to.point)) { length -> Units.shown.length(length) }.orEmpty() })
    if (fromMoved) offerLink(id, toolArrows(), to)
}

/**
 * Takes the place clicked, [place], for the open move tool's point to point: the point to move, on the volume [on]
 * where it is on one, then where it goes; nothing, point to point ended, where nothing on the model was clicked.
 */
internal fun Session.pointPicked(place: Pair<Vec3, Snapped>?, on: BodyId? = null) {
    val open = view.tool ?: return
    val from = open.from
    if (place == null || from != null) {
        open.waitingFor = null
        open.from = null
    }
    when {
        place == null -> Unit
        from == null -> {
            open.from = place.first
            open.fromMoved = on in open.bodies
        }
        else -> pointToPoint(from, SnapTarget(place.first, place.second), open.fromMoved)
    }
}
