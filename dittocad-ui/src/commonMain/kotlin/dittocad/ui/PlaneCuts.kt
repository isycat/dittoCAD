package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey

/** The construction plane selected, of any kind; null where the selection is anything else. */
internal fun Session.selectedPlane(): FeatureId? = (view.selection as? Selection.Feature)?.id?.takeIf { id ->
    (part.features.firstOrNull { it.id == id }?.definition as? FeatureDefinition.Construction)?.datum?.isPlane == true
}

/** Whether construction plane [plane] is a cutting plane. */
internal fun Session.cuts(plane: FeatureId): Boolean =
    (part.features.firstOrNull { it.id == plane }?.definition as? FeatureDefinition.Construction)?.cutting != null

/**
 * Makes construction plane [plane] a cutting plane, splitting every volume it crosses into the pieces on each side, or
 * a plain plane again where [cutting] is false: one element either way, the plane itself.
 */
fun Session.setCutting(plane: FeatureId, cutting: Boolean) = update(plane) { current ->
    val definition = current.definition as? FeatureDefinition.Construction ?: return@update current
    current.copy(definition = definition.copy(cutting = if (cutting) definition.cutting ?: Cutting() else null))
}

/**
 * Cuts with flat face [face]: a cutting plane on the face, linked to it so it follows the face through edits, its front
 * the side the face looks out to, splitting every volume the face's plane crosses. Selects the plane.
 */
fun Session.cutWith(face: FaceKey) {
    if (face.face.surface !is Plane) return
    add(CUTTING_PLANE, FeatureDefinition.Construction(Datum.OnFace(linkTo(BodyId(face.body), face.face.name)), Cutting()))
}

private const val CUTTING_PLANE = "cutting plane"

/**
 * Makes what feature [feature] leaves in pieces that do not touch go on as one derived volume per piece, or as one
 * volume again where [apart] is false: an extrusion of separate regions split into one per region, say.
 */
fun Session.setApart(feature: FeatureId, apart: Boolean) = update(feature) { it.copy(apart = apart) }

/**
 * What made the pieces selected, a piece or a side's pieces together, where they came apart and can be kept together:
 * a cutting plane whose sides go on as separate pieces, or a feature set apart. Null for anything else.
 */
internal fun Session.piecesApart(): Derivation? {
    val pieces = when (val selection = view.selection) {
        is Selection.Body -> listOf(selection.id)
        is Selection.Bodies -> selection.ids
        else -> emptyList()
    }
    // Only where a side did come apart: a single piece has nothing to keep together.
    return pieces.firstNotNullOfOrNull { evaluation.derived[it] }?.takeIf { it.count > 1 }?.takeIf { derivation ->
        val by = part.features.firstOrNull { it.id == derivation.by }
        val cutting = (by?.definition as? FeatureDefinition.Construction)?.cutting
        if (derivation.side != null) cutting?.separate == true else by?.apart == true
    }
}

/**
 * Keeps the pieces selected together (as "Pieces: Together" does in the inspector): a cutting plane's sides each go on
 * as one volume, or a feature set apart goes on as one volume again. One change, which undo takes back.
 */
fun Session.keepPiecesTogether() {
    val derivation = piecesApart() ?: return
    if (derivation.side == null) return setApart(derivation.by, false)
    update(derivation.by) { current ->
        val definition = current.definition as? FeatureDefinition.Construction ?: return@update current
        current.copy(definition = definition.copy(cutting = definition.cutting?.copy(separate = false)))
    }
}
