package dittocad.model.document

import kotlinx.serialization.Serializable

/**
 * The location of a face: an attribute of the element the face belongs to, never an element of its own, beside its
 * rotations. The face is carried whole by [location], three lengths in the element's own coordinates, the faces round
 * it stretching or shrinking to meet it, before it rotates. Where [body] is named, only that body's face moves. Format 126.
 */
@Serializable
data class FaceLocation(val face: FaceReference, val location: List<String>, val body: BodyId? = null) {
    /** The parameters it reads. */
    fun namesRead(): Set<String> = location.flatMap(::namesIn).toSet()

    /** This, found by [to] wherever it was found by [from]. */
    fun repointing(from: FaceReference, to: FaceReference) = copy(face = face.repointed(from, to))

    /** This, or none where it reads [reference]. */
    fun without(reference: FeatureReference): FaceLocation? = takeIf { (reference as? FeatureReference.Face)?.face != face }
}

/** This holder of a face's location with [location] that face's location, in place of the one it had (none where it is nothing). */
fun Feature.locatedAt(location: FaceLocation): Feature {
    val kept = locationsHeld.filterNot { it.face == location.face && it.body == location.body }
    return locating(if (location.location.all(::isNothing)) kept else kept + location)
}

/**
 * The part with the face locations [holder] holds set to [locations], those that move nothing left out; an extension
 * or cut of a face alone that then moves nothing at all is taken away, never kept as a move of nothing (Model: we keep
 * the current state, not its history; owner, 2026-11-26).
 */
fun Part.locatingIn(holder: FeatureId, locations: List<FaceLocation>): Part {
    val next = updating(holder) { it.locating(locations.filterNot { location -> location.location.all(::isNothing) }) }
    return if (next.feature(holder).movesNothing) next.copy(features = next.features.filterNot { it.id == holder }) else next
}

/** Whether this is an extension or cut of a face alone that moves, turns and carries nothing. */
val Feature.movesNothing: Boolean
    get() = (definition as? FaceMoveFeature)?.let {
        isNothing(it.distance) && it.others.isEmpty() && it.rotations.isEmpty() && it.locations.isEmpty()
    } == true
