package dittocad.ui

import androidx.compose.runtime.compositionLocalOf
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId

/**
 * The value a feature is made around, open for typing as it is made: the [field] of [feature], where on the model its
 * size shows, else in the inspector. [onModel] is null until the viewport has looked for it there.
 */
data class Opening(val feature: FeatureId, val field: SizeField, val onModel: Boolean? = null)

/**
 * The value a feature of [definition] is made around, typed first: a fillet's radius, a chamfer's distance, an
 * extrusion's depth, a shell's walls, a draft's or a revolve's angle, a pattern's count; null for one made without.
 */
internal fun leadingSize(definition: FeatureDefinition): SizeField? = when (definition) {
    is FeatureDefinition.Extrude -> SizeField.DISTANCE.takeIf { definition.extent == Extent.Distance }
    is FeatureDefinition.FaceMove -> SizeField.DISTANCE
    is FeatureDefinition.Pattern -> SizeField.COUNT
    is FeatureDefinition.Revolve -> SizeField.ANGLE
    is FeatureDefinition.Shell -> SizeField.THICKNESS
    is FeatureDefinition.Draft -> SizeField.ANGLE
    is FeatureDefinition.Blend -> if (definition.shape == BlendShape.FILLET) SizeField.RADIUS else SizeField.DISTANCE
    is FeatureDefinition.Code, is FeatureDefinition.Mirror, is FeatureDefinition.Sweep, is FeatureDefinition.PlaneCut,
    is FeatureDefinition.Construction, is FeatureDefinition.Sketch, is FeatureDefinition.Imported,
    -> null
}

/**
 * Selects [id], just made, with the value it is made around open and selected, so what is typed replaces it and Enter
 * takes it; made and valued, it is one edit to undo.
 */
internal fun Session.made(id: FeatureId) {
    val from = view.selection
    view.select(Selection.Feature(id))
    making = JustMade(id, from, document)
    // Evaluated already, it may have failed as made.
    if (!evaluating && refusedMaking()) return
    val field = leadingSize(part.feature(id).definition) ?: return
    view.opening = Opening(id, field)
    made = document
}

/** [feature], just made into [into], with what was picked before, [from]. */
internal class JustMade(val feature: FeatureId, val from: Selection, val into: Document)

/** Whether [next] is the document with only the value [feature] is made around changed: that value typed, nothing else. */
internal fun Session.valuesOnly(feature: FeatureId, next: Document): Boolean {
    val changed = next.parts.firstOrNull { it.id == active }?.features?.firstOrNull { it.id == feature } ?: return false
    val value = leadingValue(changed.definition) ?: return false
    return document.updatingPart(active) { part ->
        part.updating(feature) { it.copy(definition = withLeadingValue(it.definition, value)) }
    } ==
        next
}

/** The value a feature of [definition] is made around, as written; null for one made without. */
private fun leadingValue(definition: FeatureDefinition): String? = when (definition) {
    is FeatureDefinition.Extrude -> definition.distance
    is FeatureDefinition.FaceMove -> definition.distance
    is FeatureDefinition.Pattern -> definition.count
    is FeatureDefinition.Revolve -> definition.angle
    is FeatureDefinition.Shell -> definition.thickness
    is FeatureDefinition.Draft -> definition.angle
    is FeatureDefinition.Blend -> definition.size
    else -> null
}.takeIf { leadingSize(definition) != null }

/** [definition] with the value it is made around written [value]. */
private fun withLeadingValue(definition: FeatureDefinition, value: String): FeatureDefinition = when (definition) {
    is FeatureDefinition.Extrude -> definition.copy(distance = value)
    is FeatureDefinition.FaceMove -> definition.copy(distance = value)
    is FeatureDefinition.Pattern -> definition.copy(count = value)
    is FeatureDefinition.Revolve -> definition.copy(angle = value)
    is FeatureDefinition.Shell -> definition.copy(thickness = value)
    is FeatureDefinition.Draft -> definition.copy(angle = value)
    is FeatureDefinition.Blend -> definition.copy(size = value)
    else -> definition
}

/** The field that opens in the inspector for typing, while what was just made opens there; null while none does. */
internal val LocalOpening = compositionLocalOf<InspectorOpening?> { null }

/** The inspector's field [label] to open for typing, and [close] once it has been. */
internal class InspectorOpening(val label: String, val close: () -> Unit)
