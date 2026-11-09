package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.frameOn
import dittocad.viewport.FaceKey

/** The construction plane selected, of either kind; null where the selection is anything else. */
internal fun Session.selectedPlane(): FeatureId? = (view.selection as? Selection.Feature)?.id?.takeIf { id ->
    val datum = (part.features.firstOrNull { it.id == id }?.definition as? FeatureDefinition.Construction)?.datum
    datum is Datum.Plane || datum is Datum.ThroughPoints
}

/** Cuts what construction plane [plane] meets: what lies in front of it, along its normal, is cut away. Selects the cut. */
fun Session.cutWith(plane: FeatureId) = add(CUT, FeatureDefinition.PlaneCut(plane))

/**
 * Cuts with the plane of flat face [face]: a construction plane on the face, and a cut by it that takes away what lies
 * beyond the face, on the side it faces, made as one edit in the element being edited. Selects the cut.
 */
fun Session.cutWith(face: FaceKey) {
    val surface = face.face.surface as? Plane ?: return
    val datum = ConstructionPicks.planeOn(face) ?: return
    val outward = if (face.face.forward) surface.frame.z else -surface.frame.z
    // A plane parallel to the model's faces its own way; one through three points faces as the face's surface does.
    val normal = if (datum is Datum.Plane) frameOn(datum.plane, Vec3.ZERO).z else surface.frame.z
    val names = part.features.map { it.name }
    val (planed, plane) = part.adding(freeName(PLANE, names), FeatureDefinition.Construction(datum), element = view.editing)
    val (cut, id) = planed.adding(
        freeName(CUT, names + planed.features.map { it.name }),
        FeatureDefinition.PlaneCut(plane, flipped = (normal dot outward) < 0.0),
        element = view.editing,
    )
    change(cut)
    view.select(Selection.Feature(id))
}

private const val CUT = "cut"
private const val PLANE = "plane"
