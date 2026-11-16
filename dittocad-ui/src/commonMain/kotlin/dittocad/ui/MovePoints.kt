package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.MoveFeature
import dittocad.model.document.TurnAxis

/** The open move tool's move's arrows, as they stand now, for aiming at a place on the model and bringing them there. */
internal fun Session.toolArrows(): List<Handle> = view.tool?.move?.let(part::featureOrNull)
    ?.let { originHandlesOf(it, evaluation.parameters.inScope, evaluation.offsetOf(it.element)) }.orEmpty()

/**
 * Stands the open move tool's handle at [point], where it was clicked on the model, nothing moved: the move's pivot
 * goes where the handle then stands before it is carried. Turning about X, Y or Z through the pivot, the move is
 * carried back as far as the turn about the new pivot would take what it moves away.
 */
internal fun Session.pivotTo(point: Vec3) {
    val id = view.tool?.move ?: return
    val move = part.featureOrNull(id) ?: return
    val definition = move.definition as? MoveFeature ?: return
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
        listOf(moved, carried).zip(listOf(Target::Pivot, Target::Origin)).flatMap { (at, target) ->
            listOf(at.x, at.y, at.z).mapIndexed { axis, length -> Change(target(axis), startingSize(length)) }
        },
    )
}

/**
 * Moves what the open move tool moves so that [from] lands on [to], a snap action: the handle first stands at [from],
 * nothing moved, then is brought to [to], and a link to it is offered as after any snap. Opened by the move handle of
 * something placed by its own origin, the tool adds a move for it.
 */
internal fun Session.pointToPoint(from: Vec3, to: SnapTarget) {
    val open = view.tool ?: return
    val id = open.move ?: addMove(open.bodies, ToolHandle.MOVE).also { open.move = it }
    pivotTo(from)
    val arrows = toolArrows()
    dragTo(id, arrows.flatMap { it.drag(it.lengthReaching(to.point)) { length -> Units.shown.length(length) }.orEmpty() })
    offerLink(id, toolArrows(), to)
}

/**
 * Takes the place clicked, [place], for the open move tool's point to point: the point to move, then where it goes;
 * nothing, point to point ended, where nothing on the model was clicked.
 */
internal fun Session.pointPicked(place: Pair<Vec3, Snapped>?) {
    val open = view.tool ?: return
    val from = open.from
    if (place == null || from != null) {
        open.pointing = false
        open.from = null
    }
    when {
        place == null -> Unit
        from == null -> open.from = place.first
        else -> pointToPoint(from, SnapTarget(place.first, place.second))
    }
}
