package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.parametersAbove
import dittocad.model.evaluation.byLevel
import dittocad.model.evaluation.evaluateExpression

/**
 * The one feature selected and the features it separates into by element, each with the level it is made at: one per
 * element its edges or faces lie in. Null where nothing but one such feature is selected, or all it reads lies in one.
 */
internal fun Session.separable(): Pair<Feature, List<Pair<ElementId?, FeatureDefinition>>>? {
    val feature = (view.selection as? Selection.Feature)?.let { part.featureOrNull(it.id) } ?: return null
    return part.byLevel(feature, evaluation).takeIf { it.size > 1 }?.let { feature to it }
}

/**
 * Separates the one feature selected by element (report 452): one of its kind in each element
 * its edges or faces lie in, each placed there, all reading one new parameter holding the size they are made around.
 * One undo step; the new features are selected.
 */
fun Session.separateByElement() {
    val (feature, separated) = separable() ?: return
    val size = leadingValue(feature.definition)
    val shared = size?.let { parameterNameFor(feature.name) }
    // The feature is replaced, not deleted: what edits its faces stays, as it did (Part.deleting would take it too).
    val sized = shared?.let { part.withParameter(it, size) } ?: part
    val start = sized.copy(features = sized.features.filterNot { it.id == feature.id })
    val (next, made) = separated.fold(start to emptyList<FeatureId>()) { (at, ids), (level, definition) ->
        val linked = shared?.let { withLeadingValue(definition, it) } ?: definition
        val (added, id) = at.adding(freeName(feature.name, at.features.map { it.name }), linked, element = level)
        added.updating(id) { it.copy(suppressed = feature.suppressed) } to ids + id
    }
    change(next)
    view.select(rowsOf(made.map(Selection::Feature)))
}

/** A parameter name free in the part, the assemblies it is in and the document, made of [base]'s letters and digits, for the size it holds. */
private fun Session.parameterNameFor(base: String): String {
    val stem = base.filter { it.isLetterOrDigit() }.takeIf { it.firstOrNull()?.isLetter() == true } ?: SIZE_STEM
    val taken = (part.parameters + document.parametersAbove(active)).map { it.name }.toSet()
    return generateSequence(1) { it + 1 }.map { if (it == 1) "${stem}_size" else "${stem}_size$it" }.first { it !in taken }
}

private const val SIZE_STEM = "shared"

/**
 * Writes [written] for a size of a feature now written [current]: where that is a parameter of the part alone and
 * [written] a number, into the parameter, so every feature reading it changes alike, as a drag of such a size does;
 * else through [set], for that feature alone.
 */
internal fun Session.writeSize(current: String, written: String, set: (String) -> Unit) {
    val name = current.trim()
    val number = evaluateExpression(written, emptyMap()).valueOrNull() != null
    if (number && part.parameters.any { it.name == name }) change(part.withParameter(name, written)) else set(written)
}
