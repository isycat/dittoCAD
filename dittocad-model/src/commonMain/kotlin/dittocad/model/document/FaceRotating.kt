package dittocad.model.document

import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.word

/**
 * A face's rotation is an attribute of the element the face belongs to, never an element of its own. The feature that
 * holds the rotations of [face]: the one feature that made it, where nothing after it moves or reads the face and
 * [about] is there by then; else the extension or cut of the face alone that moves it last, where nothing after that
 * moves or reads it; else none, and a rotation of it makes one, moved by nothing.
 */
fun Part.rotationHolderOf(face: FaceReference, about: RotationAxis, body: BodyId? = null): Feature? {
    val maker = makerHolding(face, about, body)
    // What moves or reads the face after what made it: its rotation goes after them, so where it lies now is what turns.
    val after = features.filter { it.id != maker?.id && (face in it.definition.facesMoved || face in it.definition.facesRead) }
    return when {
        maker != null && after.isEmpty() -> maker
        else -> after.lastOrNull()?.takeIf { it.rotatesAlone(face, body) }
    }
}

/** The rotations of [face] that [holder] holds. */
fun Feature.rotationsOf(face: FaceReference): List<FaceRotation> = rotationsHeld.filter { it.face == face }

/**
 * The part with [rotation] made the last rotation of its face where the face's rotations are held: the last one of that
 * face, about the same axis, set to it (none where its angle is nothing), or it added after the rest. Where nothing
 * holds them, an extension or cut of the face alone is made in [element] to hold it.
 */
fun Part.rotatingFace(rotation: FaceRotation, element: ElementId?): Part {
    val holder = rotationHolderOf(rotation.face, rotation.about, rotation.body)
        ?: return if (isNothing(rotation.angle)) {
            this
        } else {
            rotation.alone().let { adding(it.word, it, element = element).first }
        }
    val held = holder.rotationsHeld
    val last = held.indexOfLast { it.face == rotation.face }.takeIf {
        it >= 0 && held[it].about == rotation.about &&
            held[it].body == rotation.body
    }
    val next = when {
        last == null -> held + rotation
        isNothing(rotation.angle) -> held.filterIndexed { index, _ -> index != last }
        else -> held.mapIndexed { index, old -> if (index == last) rotation else old }
    }
    return updating(holder.id) { it.holding(next) }
}

private fun Part.makerHolding(face: FaceReference, about: RotationAxis, body: BodyId?): Feature? {
    val maker = featuresIn(face).singleOrNull()?.let(::featureOrNull)?.takeIf { it.link == null && body == null } ?: return null
    if (maker.definition is FaceMoveFeature) return null
    val at = features.indexOf(maker)
    val axisFrom = about.faces.flatMap(::featuresIn) + listOfNotNull((about as? RotationAxis.Construction)?.feature)
    return maker.takeIf { axisFrom.all { source -> source == maker.id || features.indexOfFirst { it.id == source } in 0 until at } }
}

private fun Feature.rotatesAlone(face: FaceReference, body: BodyId?): Boolean = !suppressed && link == null &&
    (definition as? FaceMoveFeature)?.let { it.face == face && it.others.isEmpty() && it.body == body } == true

/** The rotations of faces it holds: an extension's or cut's of its face, or what made the faces'. */
val Feature.rotationsHeld: List<FaceRotation> get() = (definition as? FaceMoveFeature)?.rotations ?: faceRotations

/** This holding [rotations] as the rotations of its faces. */
fun Feature.holding(rotations: List<FaceRotation>): Feature =
    (definition as? FaceMoveFeature)?.let { copy(definition = it.copy(rotations = rotations)) } ?: copy(faceRotations = rotations)

/** An extension or cut of this rotation's face alone, moving it by nothing and holding this rotation of it. */
fun FaceRotation.alone(): FaceMoveFeature = FaceMoveFeature(face, UNMOVED, body, rotations = listOf(this))
