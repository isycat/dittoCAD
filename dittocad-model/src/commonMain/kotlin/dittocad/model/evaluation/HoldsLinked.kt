package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle

/**
 * Faces held in another's plane or at a distance from it, kept as elements of their own before format 124, as they are
 * now (Model: links): each the extension or cut of its face, by as far as the hold took it, its arrow linked to the face
 * it was held to, standing the hold's distance off it, so the part is made as it was and goes on holding. Holds of other
 * kinds stay as they are.
 */
internal class HoldsLinked(private val part: Part, private val evaluation: Evaluation) {
    /** The part with each such hold an extension or cut, and the links that hold them. */
    fun linked(): Pair<Part, List<SnapLink>> {
        val made = part.features.mapNotNull { feature -> moveOf(feature)?.let { (move, link) -> feature.id to (move to link) } }.toMap()
        return part.copy(
            features = part.features.map { feature -> made[feature.id]?.let { feature.copy(definition = it.first) } ?: feature },
        ) to made.values.map { it.second }
    }

    private fun moveOf(feature: Feature): Pair<FaceMoveFeature, SnapLink>? {
        val hold = (feature.definition as? FaceConstraintFeature)?.takeIf {
            !feature.suppressed && feature.link == null &&
                it.holds in LINKED
        }
        val faces = hold?.let { facesOf(feature, it) } ?: return null
        val (was, now, held) = faces
        val out = now.normalAt(middleOf(now)).normalized()
        val middle = middleOf(now)
        val onHeld = middle - out * ((middle - middleOf(held.second)) dot out)
        val anchor = facePointAt(part.id, held.first, held.second, onHeld, evaluation.bodies) ?: return null
        // How far the face stands off the one held to, along its arrow, its outward normal: the hold's own distance.
        val offset = when {
            hold.holds == FaceConstraintKind.COINCIDENT -> ""
            ((middle - onHeld) dot out) < 0.0 -> "-(${hold.distance})"
            else -> hold.distance
        }
        val move = FaceMoveFeature(hold.moved, "${round((middle - middleOf(was)) dot out)} mm", hold.body)
        return move to SnapLink(SnappedHandle(part.id, HandleOwner.Feature(feature.id), listOf(ARROW)), anchor, offset)
    }

    /** The face [hold] moved, before it and after, and the face it is held to, with its body; null where one is not there. */
    private fun facesOf(feature: Feature, hold: FaceConstraintFeature): Triple<Face, Face, Pair<BodyId, Face>>? {
        val (id, after) = evaluation.featureBodies[feature.id].orEmpty().entries.singleOrNull() ?: return null
        val moved = FaceName(hold.moved.value)
        val was = before(feature, id)?.named(moved)
        val now = after.named(moved)
        val held = evaluation.bodies.entries.firstNotNullOfOrNull { (body, it) -> it.named(FaceName(hold.held.value))?.let { body to it } }
        return if (was == null || now == null || held == null) null else Triple(was, now, held)
    }

    private fun before(feature: Feature, id: BodyId): Body? {
        val at = evaluation.order.indexOf(feature.id).takeIf { it > 0 } ?: return null
        return evaluation.order.subList(0, at).asReversed().firstNotNullOfOrNull { evaluation.featureBodies[it]?.get(id) }
    }

    private fun Body.named(name: FaceName): Face? = faces.firstOrNull { it.name == name || name in it.origins }

    private fun middleOf(face: Face): Vec3 = dittocad.model.evaluation.middleOf(face)

    // Written to the micrometre, as a snap writes a length.
    private fun round(length: Double): String = (kotlin.math.round(length * MICRONS) / MICRONS).toString()

    private companion object {
        val LINKED = setOf(FaceConstraintKind.DISTANCE, FaceConstraintKind.COINCIDENT)

        // The name of a face move's arrow, as the view names it.
        const val ARROW = "Distance"
        const val MICRONS = 1000.0
    }
}
