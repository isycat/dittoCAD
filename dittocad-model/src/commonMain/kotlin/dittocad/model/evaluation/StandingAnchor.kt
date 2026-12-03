package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId

/**
 * A place on the faces of one volume carried into its part by [own], read where its solid stands: [solids] holds that
 * solid alone, and [anchor] the place with the point it was found near carried there. What is found on it is carried
 * back out by [own]; nothing is laid out.
 */
internal class StandingAnchor(val solids: Map<BodyId, Body>, val anchor: Anchor, val own: Transform)

/**
 * This place read where the solid it lies on stands, where it lies on the faces of one volume among [bodies] that its
 * motion carries into the part; null where it reads more than one volume, or its volume stands in the part already.
 */
@OptIn(RawPlacing::class)
internal fun Anchor.standing(bodies: Map<BodyId, Body>): StandingAnchor? {
    val id = when (this) {
        is Anchor.Corner, is Anchor.OnEdge, is Anchor.Centre, is Anchor.OnFace -> faces.firstOrNull()?.body
        else -> null
    } ?: return null
    if (faces.any { it.body != id } || bodies !is VolumesBehind) return null
    val volume = bodies.volumeOf(id) ?: return null
    val own = volume.own ?: return null
    val back = own.inverse()
    fun List<Double>.back() = back.point(Vec3(this[0], this[1], this[2])).let { listOf(it.x, it.y, it.z) }
    val carried = when (this) {
        is Anchor.Corner -> copy(near = near.back())
        is Anchor.OnEdge -> copy(near = near.back())
        is Anchor.Centre -> copy(near = near.back())
        else -> this
    }
    return StandingAnchor(mapOf(id to volume.solid), carried, own)
}

/** The solid behind body [id] among these where it stands, and the motion carrying it into the part: null where it stands there. */
@OptIn(RawPlacing::class)
internal fun Map<BodyId, Body>.standingOf(id: BodyId): Pair<Body, Transform?>? = volumeOf(id)?.let { it.solid to it.own }

/** This carrier, found where a solid stands, carried into the part by [own]. */
internal fun Carrier.carried(own: Transform): Carrier = when (this) {
    is Carrier.Point -> Carrier.Point(own.point(at))
    is Carrier.Through -> Carrier.Through(own.point(at), own.direction(way))
    is Carrier.Flat -> Carrier.Flat(own.point(at), own.direction(normal))
}
