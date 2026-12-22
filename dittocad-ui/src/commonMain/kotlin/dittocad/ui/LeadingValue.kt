package dittocad.ui

import androidx.compose.runtime.compositionLocalOf
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SolidShape
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.Problem

/**
 * The value a feature is made around, open for typing as it is made: the [field] of [feature], where on the model its
 * size shows, else in the inspector. [onModel] is null until the viewport has looked for it there.
 */
data class Opening(val feature: FeatureId, val field: SizeField, val onModel: Boolean? = null)

/** What Enter on several rows picked gives the keys to: the inspector's value box [label], or, where null, the inspector. */
data class InspectorFocus(val label: String?)

/**
 * The value a feature of [definition] is made around, typed first: a fillet's radius, a chamfer's distance, an
 * extrusion's depth, a shell's walls, a draft's or a revolve's angle, a pattern's count, a sweep's portion; null for one
 * made without.
 */
internal fun leadingSize(definition: FeatureDefinition): SizeField? = when (definition) {
    is ExtrudeFeature -> SizeField.DISTANCE.takeIf { definition.extent == Extent.Distance }
    is FaceMoveFeature -> SizeField.DISTANCE
    is PatternFeature -> SizeField.COUNT
    is RevolveFeature -> SizeField.ANGLE
    is ShellFeature -> SizeField.THICKNESS
    is DraftFeature -> SizeField.ANGLE
    is BlendFeature -> if (definition.shape == BlendShape.FILLET) SizeField.RADIUS else SizeField.DISTANCE
    is ImportedFeature -> if (definition.sphere != null) SizeField.RADIUS else null
    is ConstructionFeature -> definition.datum.leading()?.first
    is SweepFeature -> SizeField.PORTION
    is CodeFeature, is MirrorFeature, is PlaneCutFeature, is SketchFeature, is LoftFeature, is FaceDeleteFeature,
    is FaceConstraintFeature,
    -> null
}

/**
 * Selects [id], just made, with the value it is made around open and selected, so what is typed replaces it and Enter
 * takes it; made and valued, it is one edit to undo.
 */
internal fun Session.made(id: FeatureId, from: Selection = view.selection) {
    view.select(Selection.Feature(id))
    // A tool that acts on what is picked on the model goes on taking picks as it is made: each edge, face or volume
    // clicked is added to it or taken from it, in its own edit context, until it is left (owner, 2026-11-16).
    // Cancelled there, the making is taken back with all done after it. Anything else a command makes opens so as the
    // command ends ([openMadeAsTool]).
    view.madeFrom = (historyLength - 1).coerceAtLeast(0)
    view.lastMade = id
    if (facesOf(part.feature(id).definition) != null) openMadeAsTool()
    making = JustMade(listOf(id), from, document)
    // Evaluated already, it may have failed as made.
    if (!evaluating && refusedMaking()) return
    val field = leadingSizeOf(id) ?: return
    view.opening = Opening(id, field)
    made = document
}

/**
 * Opens what was just made ([PartView.lastMade]) as a tool, in its own edit context, where nothing else is open: Enter applies
 * it, Escape takes it back with all done after it, however it was started (report 658).
 */
internal fun Session.openMadeAsTool() {
    val id = view.lastMade?.takeIf { part.featureOrNull(it) != null } ?: return
    view.lastMade = null
    // Anything open already, a tool, a wait for a pick or a sketch, stays as it is; a wait for a pick of its own, as a
    // pattern made without its line waits for one, is part of its tool, which Enter applies once the wait ends.
    val ownWait = view.pickingFace == id || view.pickingCurves?.feature == id
    val otherOpen = openTool() != null && view.operation != id
    if ((otherOpen && !ownWait) || view.sketch.feature != null) return
    val (face, curves) = view.pickingFace to view.pickingCurves
    if (view.operation != id) view.enter(view.editing, id)
    if (ownWait) {
        view.pickingFace = face
        view.pickingCurves = curves
    }
    operationFrom = view.madeFrom
    operationMaking = true
}

/**
 * Marks [ids] as just made together from what was [picked], which stays picked: any of them failing as made, none is
 * kept, as [made] keeps none; and [otherwise] is asked to do what was meant another way, the failure said only where it
 * does not.
 */
internal fun Session.madeWhole(ids: List<FeatureId>, picked: Selection, otherwise: (Problem) -> Boolean = { false }) {
    making = JustMade(ids, picked, document, otherwise)
    if (!evaluating) refusedMaking()
}

/**
 * [features], just made together into [into], with what was picked before, [from]; [otherwise] does what was meant
 * another way where they fail as made, and says whether it did.
 */
internal class JustMade(
    val features: List<FeatureId>,
    val from: Selection,
    val into: Document,
    val otherwise: (Problem) -> Boolean = { false },
)

/** Whether [next] is the document with only the value [feature] is made around changed: that value typed, nothing else. */
internal fun Session.valuesOnly(feature: FeatureId, next: Document): Boolean {
    document.leadingLink(active, feature)?.let { link ->
        val typed = next.snapLinks.firstOrNull { it.handle == link.handle && it.to == link.to } ?: return false
        return document.withOffset(link, typed.offset) == next
    }
    val changed = next.partsById[active]?.featureOrNull(feature) ?: return false
    val value = leadingValue(changed.definition) ?: return false
    return document.updatingPart(active) { part ->
        part.updating(feature) { it.copy(definition = withLeadingValue(it.definition, value)) }
    } ==
        next
}

/** The value a feature of [definition] is made around, as written; null for one made without. */
internal fun leadingValue(definition: FeatureDefinition): String? = when (definition) {
    is ExtrudeFeature -> definition.distance
    is FaceMoveFeature -> definition.distance
    is PatternFeature -> definition.count
    is RevolveFeature -> definition.angle
    is ShellFeature -> definition.thickness
    is DraftFeature -> definition.angle
    is BlendFeature -> definition.size
    is ImportedFeature -> definition.sphere?.radius
    is ConstructionFeature -> definition.datum.leading()?.second
    is SweepFeature -> definition.portion
    else -> null
}.takeIf { leadingSize(definition) != null }

/** [definition] with the value it is made around written [value]. */
internal fun withLeadingValue(definition: FeatureDefinition, value: String): FeatureDefinition = when (definition) {
    is ExtrudeFeature -> definition.copy(distance = value)
    is FaceMoveFeature -> definition.copy(distance = value)
    is PatternFeature -> definition.copy(count = value)
    is RevolveFeature -> definition.copy(angle = value)
    is ShellFeature -> definition.copy(thickness = value)
    is DraftFeature -> definition.copy(angle = value)
    is BlendFeature -> definition.copy(size = value)
    is ImportedFeature -> if (definition.sphere != null) definition.copy(shape = SolidShape.Sphere(value)) else definition
    is ConstructionFeature -> definition.datum.leading()?.first?.let { field ->
        definition.copy(datum = definition.datum.withLeading(field, value))
    } ?: definition
    is SweepFeature -> definition.copy(portion = value)
    else -> definition
}

/** The field that opens in the inspector for typing, while what was just made opens there; null while none does. */
internal val LocalOpening = compositionLocalOf<InspectorOpening?> { null }

/**
 * The inspector's field [label] to open for typing, [close] once it has been, and [escaped] where Escape is pressed in
 * it as it is open: one Escape takes back the tool it opened with, as on the model.
 */
internal class InspectorOpening(val label: String, val close: () -> Unit, val escaped: () -> Unit = {})

/**
 * The number construction geometry is made around, open to type as it is made (owner reports 614, 615): a plane's angle
 * about a line, its offset out from a face or a plane, a point's portion of the way along an edge.
 */
internal fun Datum.leading(): Pair<SizeField, String>? = when (this) {
    is Datum.AtAngle -> SizeField.ANGLE to angle
    is Datum.OnFace -> SizeField.DISTANCE to origin[2]
    is Datum.Fixed -> SizeField.DISTANCE to origin[2]
    is Datum.Between -> along?.let { SizeField.PORTION to it }
    else -> null
}

/** This construction geometry with the number it is made around, where that is [field], written [value]. */
internal fun Datum.withLeading(field: SizeField, value: String): Datum = when {
    leading()?.first != field -> this
    this is Datum.AtAngle -> copy(angle = value)
    this is Datum.OnFace -> copy(origin = origin.take(2) + value)
    this is Datum.Fixed -> copy(origin = origin.take(2) + value)
    this is Datum.Between -> copy(along = value)
    else -> this
}
