package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PlaneReference
import dittocad.model.evaluation.frameOn
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey

/** The construction plane selected, of either kind; null where the selection is anything else. */
internal fun Session.selectedPlane(): FeatureId? = (view.selection as? Selection.Feature)?.id?.takeIf { id ->
    val datum = (part.features.firstOrNull { it.id == id }?.definition as? FeatureDefinition.Construction)?.datum
    datum is Datum.Plane || datum is Datum.ThroughPoints
}

/** Cuts what construction plane [plane] meets: what lies in front of it, along its normal, is cut away. Selects the cut. */
fun Session.cutWith(plane: FeatureId) = add(CUT, FeatureDefinition.PlaneCut(PlaneReference.Construction(plane)))

/**
 * Cuts with the plane of flat face [face], linked to the face by how it was made so the cut follows it: what lies beyond
 * the face, on the side it faces, is cut away. Selects the cut.
 */
fun Session.cutWith(face: FaceKey) {
    val surface = face.face.surface as? Plane ?: return
    val outward = if (face.face.forward) surface.frame.z else -surface.frame.z
    // The cut reads the face's surface as the kernel holds it: its normal may face into the body.
    val link = linkTo(BodyId(face.body), face.face.name)
    add(CUT, FeatureDefinition.PlaneCut(PlaneReference.Face(link), flipped = (surface.frame.z dot outward) < 0.0))
}

private const val CUT = "cut"
