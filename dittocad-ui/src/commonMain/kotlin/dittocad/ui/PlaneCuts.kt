package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.outlined.ContentCut
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey

/** The construction plane selected, of any kind; null where the selection is anything else. */
internal fun Session.selectedPlane(): FeatureId? = (view.selection as? Selection.Feature)?.id?.takeIf { id ->
    (part.featureOrNull(id)?.definition as? ConstructionFeature)?.datum?.isPlane == true
}

/** Whether construction plane [plane] is a cutting plane. */
internal fun Session.cuts(plane: FeatureId): Boolean = (part.featureOrNull(plane)?.definition as? ConstructionFeature)?.cutting != null

/**
 * Makes construction plane [plane] a cutting plane, splitting every volume it crosses into the pieces on each side, or
 * a plain plane again where [cutting] is false: one element either way, the plane itself.
 */
fun Session.setCutting(plane: FeatureId, cutting: Boolean) = update(plane) { current ->
    val definition = current.definition as? ConstructionFeature ?: return@update current
    current.copy(definition = definition.copy(cutting = if (cutting) definition.cutting ?: Cutting() else null))
}

/**
 * Cuts with flat face [face]: a cutting plane on the face, linked to it so it follows the face through edits, its front
 * the side the face looks out to, splitting every volume the face's plane crosses. Selects the plane.
 */
fun Session.cutWith(face: FaceKey) {
    if (!face.isOn(Plane::class)) return
    add(CUTTING_PLANE, ConstructionFeature(Datum.OnFace(linkTo(BodyId(face.body), face.name)), Cutting()))
}

private val CUTTING_PLANE: String get() = Language.spoken.cuttingPlane()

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
        val by = part.featureOrNull(derivation.by)
        val cutting = (by?.definition as? ConstructionFeature)?.cutting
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
        val definition = current.definition as? ConstructionFeature ?: return@update current
        current.copy(definition = definition.copy(cutting = definition.cutting?.copy(separate = false)))
    }
}

/**
 * The commands that make a plane cutting or plain, and keep a cutting plane's or a feature's pieces together, listed
 * under [create] and [selection]; on the menu, as the inspector sets them, not the bar.
 */
internal fun planeCutCommands(create: String, selection: String): List<Command> = listOf(
    // A plane is made a cutting plane, or plain again: one element either way.
    Command(
        Commands.CUTTING_PLANE,
        Language.spoken.makeCuttingPlane(),
        create,
        Icons.Outlined.ContentCut,
        forSelection = true,
        inBar = false,
        available = { it.onPart { session -> session.selectedPlane()?.let { plane -> !session.cuts(plane) } == true } },
    ) { it.session.setCutting(checkNotNull(it.session.selectedPlane()), cutting = true) },
    Command(
        Commands.PLAIN_PLANE,
        Language.spoken.makePlainPlane(),
        create,
        PlaneIcon,
        forSelection = true,
        inBar = false,
        available = { it.onPart { session -> session.selectedPlane()?.let(session::cuts) == true } },
    ) { it.session.setCutting(checkNotNull(it.session.selectedPlane()), cutting = false) },
    // A piece, or a side's pieces, of a cutting plane or of a feature set apart, kept as one volume again.
    Command(
        Commands.KEEP_TOGETHER,
        Language.spoken.keepPiecesTogether(),
        selection,
        Icons.AutoMirrored.Outlined.CallMerge,
        forSelection = true,
        inBar = false,
        available = { it.onPart { session -> session.piecesApart() != null } },
    ) { it.session.keepPiecesTogether() },
)
