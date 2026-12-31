package dittocad.model.document

import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.word

/**
 * A face's rotation is an attribute of the element the face belongs to, never an element of its own (Model: a face
 * moved is not an element). The feature that holds the rotations of [face]: the one feature that made it, where nothing
 * after it moves the face and [about] is there by then; else the extension or cut of the face alone that moves it last;
 * else none, and a rotation of it makes one, moved by nothing. What only reads the face after its maker, a fillet round
 * its edges or a shell opening it, follows the face where it is moved: it is no reason for an element of its own. Only a
 * feature that [may] be changed holds any.
 */
fun Part.rotationHolderOf(
    face: FaceReference,
    about: RotationAxis?,
    body: BodyId? = null,
    may: (Feature) -> Boolean = { true },
): Feature? {
    val maker = makerHolding(face, about, body)
    // What moves the face after what made it: its rotation goes after them, so where it lies now is what turns.
    val after = featuresMoving(face).filter { it.id != maker?.id }
    return when {
        maker != null && after.isEmpty() -> maker.takeIf(may)
        else -> after.lastOrNull(may)?.takeIf { it.rotatesAlone(face, body) }
    }
}

/** The rotations of [face] that [holder] holds. */
fun Feature.rotationsOf(face: FaceReference): List<FaceRotation> = rotationsHeld.filter { it.face == face }

/**
 * The part with [rotation] made the last rotation of its face where the face's rotations are held: the last one of that
 * face, about the same axis, set to it (none where its angle is nothing), or it added after the rest. Where nothing
 * holds them, or what does [may] not be changed, an extension or cut of the face alone is made in [element] to hold it.
 */
fun Part.rotatingFace(rotation: FaceRotation, element: ElementId?, may: (Feature) -> Boolean = { true }): Part {
    val holder = rotationHolderOf(rotation.face, rotation.about, rotation.body, may)
        ?: return if (isNothing(rotation.angle)) {
            this
        } else {
            rotation.alone().let { adding(it.word, it, element = element).first }
        }
    return updating(holder.id) { it.rotatedTo(rotation) }
}

/**
 * This holder of a face's rotations with [rotation] the last rotation of its face: the last one of that face, about the
 * same axis, set to it (none where its angle is nothing), or it added after the rest.
 */
fun Feature.rotatedTo(rotation: FaceRotation): Feature {
    val held = rotationsHeld
    val last = held.indexOfLast { it.face == rotation.face }.takeIf {
        it >= 0 && held[it].about.sameAxisAs(rotation.about) && held[it].body == rotation.body
    }
    val next = when {
        last == null -> held + rotation
        isNothing(rotation.angle) -> held.filterIndexed { index, _ -> index != last }
        // The axis stays as it was first picked: the same line picked another way changes nothing stored.
        else -> held.mapIndexed { index, old -> if (index == last) rotation.copy(about = old.about) else old }
    }
    return holding(next)
}

private fun Part.makerHolding(face: FaceReference, about: RotationAxis?, body: BodyId?): Feature? {
    val maker = featuresIn(face).singleOrNull()?.let(::featureOrNull)?.takeIf { it.link == null && body == null } ?: return null
    if (maker.definition is FaceMoveFeature) return null
    val at = features.indexOf(maker)
    val axisFrom = about?.faces.orEmpty().flatMap(::featuresIn) + listOfNotNull((about as? RotationAxis.Construction)?.feature)
    return maker.takeIf { axisFrom.all { source -> source == maker.id || featurePlaces[source] in 0 until at } }
}

private fun Feature.rotatesAlone(face: FaceReference, body: BodyId?): Boolean = !suppressed && link == null &&
    (definition as? FaceMoveFeature)?.let { it.face == face && it.others.isEmpty() && it.body == body } == true

/** The rotations of faces it holds: an extension's or cut's of its face, or what made the faces'. */
val Feature.rotationsHeld: List<FaceRotation> get() = (definition as? FaceMoveFeature)?.rotations ?: faceRotations

/** This holding [rotations] as the rotations of its faces. */
fun Feature.holding(rotations: List<FaceRotation>): Feature =
    (definition as? FaceMoveFeature)?.let { copy(definition = it.copy(rotations = rotations)) } ?: copy(faceRotations = rotations)

/** This holding [locations] as the locations of its faces. */
fun Feature.locating(locations: List<FaceLocation>): Feature =
    (definition as? FaceMoveFeature)?.let { copy(definition = it.copy(locations = locations)) } ?: copy(faceLocations = locations)

/** An extension or cut of this rotation's face alone, moving it by nothing and holding this rotation of it. */
fun FaceRotation.alone(): FaceMoveFeature = FaceMoveFeature(face, UNMOVED, body, rotations = listOf(this))

/**
 * The feature that holds the location of [face]: as for its rotations, what made it where nothing after moves or reads
 * it, else the extension or cut of the face alone that moves it last; none where neither does.
 */
fun Part.locationHolderOf(face: FaceReference, body: BodyId? = null, may: (Feature) -> Boolean = { true }): Feature? =
    rotationHolderOf(face, null, body, may)

/** The location of [face] that [holder] holds; none where it holds none. */
fun Feature.locationOf(face: FaceReference): FaceLocation? = locationsHeld.lastOrNull { it.face == face }

/** The locations of faces it holds: an extension's or cut's of its face, or what made the faces'. */
val Feature.locationsHeld: List<FaceLocation> get() = (definition as? FaceMoveFeature)?.locations ?: faceLocations

/**
 * The part with [location] the location of its face where the face's place is held, in place of the one it had (none
 * where it is nothing). Where nothing holds it, or what does [may] not be changed, an extension or cut of
 * the face alone is made in [element] to hold it.
 */
fun Part.locatingFace(location: FaceLocation, element: ElementId?, may: (Feature) -> Boolean = { true }): Part {
    val nothing = location.location.all(::isNothing)
    val holder = locationHolderOf(location.face, location.body, may)
        ?: return if (nothing) {
            this
        } else {
            FaceMoveFeature(location.face, UNMOVED, location.body, locations = listOf(location)).let {
                adding(it.word, it, element = element).first
            }
        }
    return locatingIn(holder.id, holder.locatedAt(location).locationsHeld)
}
