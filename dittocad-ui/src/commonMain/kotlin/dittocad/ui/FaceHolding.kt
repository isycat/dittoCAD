package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.locationHolderOf
import dittocad.model.document.rotationHolderOf
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.lockedRound
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.sharedLevel
import dittocad.viewport.FaceKey

/*
 * What of a face may be changed from the edit context open, and where what cannot be is made instead: every way of moving
 * or turning a face asks here, so none changes, or adds to, what is in a locked element from outside it.
 */

/** Whether [feature] may be changed from the edit context open: no element round it is locked, or its contents, against it. */
internal fun Session.mayChange(feature: Feature): Boolean = part.lockedRound(feature.element, view.editing) == null

/** The feature holding [face]'s rotations about [about] in [of] that may be changed from here ([mayChange]). */
internal fun Session.rotationHolder(face: FaceReference, about: RotationAxis?, body: BodyId? = null, of: Part = part): Feature? =
    of.rotationHolderOf(face, about, body, ::mayChange)

/** The feature holding [face]'s location in [of] that may be changed from here ([mayChange]). */
internal fun Session.locationHolder(face: FaceReference, body: BodyId? = null, of: Part = part): Feature? =
    of.locationHolderOf(face, body, ::mayChange)

/**
 * The faces of its composite's children that [face] shows, by the names they have in the composite's own edit context: a
 * face the children's meeting alone split is the whole face there, and one made of several children's faces is each of
 * them. [face]'s own name alone for any other face.
 */
internal fun Session.childFacesOf(face: FaceKey): List<FaceName> {
    val composite = compositeOf(face) ?: return listOf(face.name)

    // The name it has inside: whole where only the children's meeting split it.
    fun inside(name: FaceName) = if (splitByJoining(name, composite)) FaceName(baseOf(name).value) else name
    val own = baseOf(face.name)
    val others = face.origins.groupBy(::baseOf).filterKeys { base ->
        base != own && part.featureOrNull(makerOf(FaceName(base.value)))?.let { part.isWithin(it.element, composite) } == true
    }.map { (base, names) -> names.firstOrNull { it.value == base.value } ?: inside(names.first()) }
    return listOf(inside(face.name)) + others
}

/** Whether [face] was split by [composite]'s children meeting, and by nothing that acts on the volume it was made on. */
private fun Session.splitByJoining(face: FaceName, composite: ElementId): Boolean {
    if (baseOf(face).value == face.value) return false
    val maker = makerOf(face)
    val made = evaluation.featureBodies[maker]?.keys.orEmpty()
    return (featuresIn(FaceReference(face.value)) - maker).all { id ->
        val level = part.featureOrNull(id)?.element
        val between = level?.let { listOf(it) + part.ancestors(it) }.orEmpty().takeWhile { it != composite }
        level != null && part.isWithin(level, composite) && between.all { part.element(it).operation == Operation.NewBody } &&
            evaluation.featureBodies[id]?.keys.orEmpty().none(made::contains)
    }
}

/**
 * The element a new face move of [face] goes in: after the outermost composite round what made the face that is not open
 * for editing and is one solid, or is locked, as on any normal solid; else the element its maker is in.
 */
internal fun Session.faceMoveLevel(face: FaceName): ElementId? {
    val made = part.featureOrNull(makerOf(face))?.element ?: return null
    val closed = (part.ancestors(made).asReversed() + made).firstOrNull { id ->
        part.element(id).let { it.joined || it.locked || it.contentsLocked } && !part.isWithin(view.editing, id)
    }
    return if (closed == null) made else part.element(closed).parent
}

/** The element what is made of [faces] together goes in: the innermost holding where each one's goes ([faceMoveLevel]). */
internal fun Session.facesLevel(faces: Collection<FaceName>): ElementId? = part.sharedLevel(faces.map(::faceMoveLevel))

/**
 * The element a new extension or cut of [face] of [part] to hold its place goes in: after a composite not open for editing
 * ([faceMoveLevel]), else as narrowly as what it acts on allows ([levelFor]).
 */
internal fun Session.newFaceMoveLevel(part: Part, face: FaceReference, evaluation: Evaluation): ElementId? {
    val name = FaceName(face.value)
    val level = faceMoveLevel(name)
    val made = part.featureOrNull(makerOf(name))?.element
    return if (level != made) level else part.levelFor(FaceMoveFeature(face, "0 mm"), view.editing, evaluation)
}
