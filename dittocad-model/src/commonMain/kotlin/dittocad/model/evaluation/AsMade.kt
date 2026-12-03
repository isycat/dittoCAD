package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.math.round

/*
 * A volume standing as it was made has no place of its own (Model: attributes): its handle stands at the middle of what
 * it makes, which the first move or link gives it as its origin, its location following, nothing moved.
 */

/** The middle of the box round what [feature] makes among [bodies], to the micrometre: where its handle stands while it stands as made. */
fun middleMadeBy(feature: FeatureId, bodies: Map<BodyId, Body>): Vec3? = middleOf(bodies) { it.creator == feature }

/** The middle of what element [element] of [part] holds among [bodies], however deep, as [middleMadeBy] finds a volume's. */
fun middleMadeWithin(part: Part, element: ElementId, bodies: Map<BodyId, Body>): Vec3? {
    val held = part.within(element)
    return middleOf(bodies) { part.featureOrNull(it.creator)?.element in held }
}

/**
 * The middle of the box round those of [bodies] [taken] keeps: each placed volume's box its solid's carried by its
 * motion ([Volume.bounds]), nothing laid out to find it.
 */
private fun middleOf(bodies: Map<BodyId, Body>, taken: (BodyId) -> Boolean): Vec3? =
    ((bodies as? VolumesBehind)?.volumes?.filterKeys(taken)?.values?.map { it.bounds } ?: bodies.filterKeys(taken).values.map { it.bounds })
        .reduceOrNull { all, box -> all.union(box) }
        ?.let { (it.min + it.max) * HALF }?.let { Vec3(micrometres(it.x), micrometres(it.y), micrometres(it.z)) }

/**
 * This feature, standing as made in a scope standing at [place], given [middle] for its own origin, its location following,
 * so nothing moves: what a move or a link of it then sets, it sets from there.
 */
internal fun Feature.centredAt(middle: Vec3, place: Transform): Feature =
    Locating.lengthsWritten(place.inverse().point(middle)).let { own -> copy(origin = own, location = own) }

/**
 * This element, standing as made in a scope standing at [place], given [middle] for its own origin, its location
 * following, so nothing moves.
 */
internal fun Element.centredAt(middle: Vec3, place: Transform): Element =
    Locating.lengthsWritten(place.inverse().point(middle)).let { own -> copy(origin = own, location = own) }

private fun micrometres(length: Double) = round(length * MICRONS) / MICRONS

private const val HALF = 0.5
private const val MICRONS = 1000.0
