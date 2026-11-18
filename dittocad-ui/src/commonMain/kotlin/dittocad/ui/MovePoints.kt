package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId

/** The open move tool's arrows, as they stand now, for aiming at a place on the model and bringing them there. */
internal fun Session.toolArrows(): List<Handle> = view.tool?.movers?.let { locationHandlesOf(it) }.orEmpty()

/**
 * Moves what the open move tool moves so that [from] lands on [to], a snap action: its location set, its rotation and
 * origin as they are (owner, 2026-11-18).
 * A link to [to] is offered, as after any snap, only where [from] is on what moves ([fromMoved]): it holds [from],
 * kept as where it stands from the origin in the mover's own axes, on [to].
 */
internal fun Session.pointToPoint(from: Vec3, to: SnapTarget, fromMoved: Boolean) {
    val open = view.tool ?: return
    val first = open.movers.firstOrNull() ?: return
    // Only carried, never turned, what moves keeps where [from] stands from its origin in its own axes.
    val own = placeOf(first).inverse().direction(from - handleOf(first))
    changeDocument(moving(document, open.movers, Transform.translation(to.point - from)))
    if (fromMoved) offerLink((first as? Mover.Volume)?.feature, toolArrows(), to, own)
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
            open.fromMoved = on in bodiesOf(open.movers)
        }
        else -> pointToPoint(from, SnapTarget(place.first, place.second), open.fromMoved)
    }
}

// How near, in millimetres, a point picked is to the handle to be where it stands.
