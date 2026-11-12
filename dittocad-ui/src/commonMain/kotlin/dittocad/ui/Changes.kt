package dittocad.ui

import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.cuts

/**
 * What an edit from [before] to [after] did, in a few words, as Undo and Redo name it: "Set Distance of plate to 25 mm",
 * "Add part Part 2", "Delete through hole". Read from the two documents, so every edit is named the same way wherever
 * it was made; an edit of several things at once is named for what it changed.
 */
fun changeBetween(before: Document, after: Document): String =
    partsChange(before, after) ?: parametersChange(before.parameters, after.parameters, "document parameter") ?: CHANGE

private fun partsChange(before: Document, after: Document): String? {
    val added = after.parts.filter { part -> before.parts.none { it.id == part.id } }
    val removed = before.parts.filter { part -> after.parts.none { it.id == part.id } }
    val changed = after.parts.mapNotNull { part -> before.parts.firstOrNull { it.id == part.id && it != part }?.let { it to part } }
    return when {
        added.size == 1 && removed.isEmpty() -> "Add part ${added.single().name}"
        removed.size == 1 && added.isEmpty() -> "Remove part ${removed.single().name}"
        added.isNotEmpty() || removed.isNotEmpty() -> "Change the parts"
        changed.size == 1 -> changed.single().let { (old, new) -> partChange(old, new) ?: "Change ${new.name}" }
        changed.size > 1 -> "Change ${changed.size} parts"
        else -> null
    }
}

private fun partChange(before: Part, after: Part): String? = orderChange(before, after) ?: regrouped(before, after) ?: when {
    before.name != after.name -> "Rename ${before.name} to ${after.name}"
    before.origin != after.origin -> "Move ${after.name}"
    before.parameters != after.parameters -> parametersChange(before.parameters, after.parameters, "parameter")
    before.elements != after.elements && before.features == after.features -> elementsChange(before.elements, after.elements)
    else -> featuresChange(before, after)
}

/** A change to the parameters, [what] they are: one added, removed or set. */
private fun parametersChange(before: List<Parameter>, after: List<Parameter>, what: String): String? {
    if (before == after) return null
    val added = after.filter { parameter -> before.none { it.name == parameter.name } }
    val removed = before.filter { parameter -> after.none { it.name == parameter.name } }
    val set = after.filter { parameter -> before.any { it.name == parameter.name && it.expression != parameter.expression } }
    return when {
        added.size == 1 && removed.isEmpty() && set.isEmpty() -> added.single().let { "Add $what ${it.name} = ${it.expression}" }
        removed.size == 1 && added.isEmpty() && set.isEmpty() -> "Remove $what ${removed.single().name}"
        set.size == 1 && added.isEmpty() && removed.isEmpty() -> set.single().let { "Set ${it.name} to ${it.expression}" }
        else -> "Change ${what}s"
    }
}

private fun elementsChange(before: List<Element>, after: List<Element>): String {
    val added = after.filter { element -> before.none { it.id == element.id } }
    val removed = before.filter { element -> after.none { it.id == element.id } }
    val renamed = after.mapNotNull { element ->
        before.firstOrNull { it.id == element.id && it.name != element.name }?.let { it to element }
    }
    val moved = after.mapNotNull { element ->
        before.firstOrNull { it.id == element.id && it.parent != element.parent }?.let { it to element }
    }
    val placed = after.filter { element -> before.any { it.id == element.id && it.origin != element.origin } }
    return when {
        added.size == 1 && removed.isEmpty() -> "Add ${added.single().name}"
        removed.size == 1 && added.isEmpty() -> "Delete ${removed.single().name}"
        renamed.size == 1 -> renamed.single().let { (old, new) -> "Rename ${old.name} to ${new.name}" }
        moved.size == 1 -> moved.single().let { (old, new) -> move(new.name, old.parent, new.parent, after) }
        placed.size == 1 -> "Move ${placed.single().name}"
        else -> "Change elements"
    }
}

private fun featuresChange(before: Part, after: Part): String? {
    val added = after.features.filter { feature -> before.features.none { it.id == feature.id } }
    val removed = before.features.filter { feature -> after.features.none { it.id == feature.id } }
    val changed = after.features.mapNotNull { feature ->
        before.features.firstOrNull { it.id == feature.id && it != feature }?.let {
            it to
                feature
        }
    }
    val madeElement = after.elements.filter { element -> before.elements.none { it.id == element.id } }
    return when {
        added.size == 1 && removed.isEmpty() -> faceMoveChange(after, added.single()) ?: "Add ${added.single().name}"
        removed.isNotEmpty() && added.isEmpty() -> removed.singleOrNull()?.let { "Delete ${it.name}" } ?: "Delete ${removed.size} volumes"
        madeElement.size == 1 && changed.size == 1 -> "Make an element of ${changed.single().second.name}"
        changed.size == 1 -> changed.single().let { (old, new) ->
            when {
                old.element != new.element -> move(new.name, old.element, new.element, after.elements)
                old.definition != new.definition -> faceMoveChange(after, new) ?: featureChange(old, new)
                else -> featureChange(old, new)
            }
        }
        changed.size > 1 -> "Change ${changed.size} volumes"
        else -> null
    }
}

/** A face move's edit, named for what it makes of its face: "Extend top of plate", "Cut top of plate"; null for any other. */
private fun faceMoveChange(part: Part, feature: Feature): String? = (feature.definition as? FaceMoveFeature)?.let {
    "${if (it.cuts) "Cut" else "Extend"} ${Names.ofFace(part, it.face.value)}"
}

private fun featureChange(before: Feature, after: Feature): String {
    val name = after.name
    return when {
        before.name != after.name -> "Rename ${before.name} to ${after.name}"
        before.suppressed != after.suppressed -> if (after.suppressed) "Suppress $name" else "Apply $name"
        before.priority != after.priority -> "Reorder $name"
        else -> definitionChange(before.definition, after.definition, name)
    }
}

private fun definitionChange(before: FeatureDefinition, after: FeatureDefinition, name: String): String = when {
    before is ExtrudeFeature && after is ExtrudeFeature -> extrudeChange(before, after, name)
    before is CodeFeature && after is CodeFeature ->
        when {
            before.operation != after.operation -> operationChange(before.operation, after.operation, name)
            before.origin != after.origin -> "Move $name"
            else -> "Edit the code of $name"
        }
    before is SketchFeature && after is SketchFeature -> "Edit $name"
    else -> "Change $name"
}

private fun extrudeChange(before: ExtrudeFeature, after: ExtrudeFeature, name: String): String = when {
    before.distance != after.distance -> "Set Distance of $name to ${after.distance}"
    before.profile != after.profile -> profileChange(before.profile, after.profile, name)
    before.operation != after.operation -> operationChange(before.operation, after.operation, name)
    before.extent != after.extent -> when (val extent = after.extent) {
        Extent.Distance -> "Run $name its distance"
        is Extent.ThroughAll -> "Run $name without end"
        is Extent.UpTo -> "Run $name up to a plane"
        is Extent.UpToFace -> "Run $name up to a face"
        is Extent.UpToFixed -> "Run $name up to a fixed plane"
    }
    before.plane != after.plane -> "Put $name on ${after.plane}"
    before.origin != after.origin -> "Move $name"
    else -> "Change $name"
}

private fun profileChange(before: ProfileDefinition, after: ProfileDefinition, name: String): String = when {
    before is ProfileDefinition.Rectangle && after is ProfileDefinition.Rectangle && before.width != after.width ->
        "Set Width of $name to ${after.width}"
    before is ProfileDefinition.Rectangle && after is ProfileDefinition.Rectangle -> "Set Height of $name to ${after.height}"
    before is ProfileDefinition.Circle && after is ProfileDefinition.Circle -> "Set Radius of $name to ${after.radius}"
    after is ProfileDefinition.Circle -> "Make $name round"
    after is ProfileDefinition.Rectangle -> "Make $name a rectangle"
    else -> "Change the profile of $name"
}

private fun operationChange(before: Operation, after: Operation, name: String): String = when {
    before::class == after::class -> "Change what $name acts on"
    after is Operation.NewBody -> "Make $name a volume of its own"
    after is Operation.Cut -> "Make $name a cut"
    after is Operation.Add -> "Make $name an add"
    else -> "Make $name an intersection"
}

/**
 * A grouping or an ungrouping (owner report 323): "Group into element 1", "Ungroup boss", "Ungroup 3". Nothing but where
 * elements and volumes stand changed, with one element made that everything moved went into, or every one moved going
 * further out, and any element gone dissolved.
 */
private fun regrouped(before: Part, after: Part): String? {
    if (before.features.map { it.id }.toSet() != after.features.map { it.id }.toSet()) return null
    val made = after.elements.filter { element -> before.elements.none { it.id == element.id } }
    val movedFeatures = after.features.filter { feature -> before.feature(feature.id).element != feature.element }
    val movedElements = after.elements.filter { element -> before.elements.any { it.id == element.id && it.parent != element.parent } }
    return when {
        made.isEmpty() -> ungrouped(before, after, movedFeatures, movedElements)
        else -> made.singleOrNull()?.takeIf { group ->
            after.elements.size == before.elements.size + 1 && (movedFeatures + movedElements).isNotEmpty() &&
                movedFeatures.all { it.element == group.id } && movedElements.all { it.parent == group.id }
        }?.let { "Group into ${it.name}" }
    }
}

/** An ungrouping: elements dissolved and volumes and elements carried further out, nothing made. */
private fun ungrouped(before: Part, after: Part, movedFeatures: List<Feature>, movedElements: List<Element>): String? {
    val gone = before.elements.filter { element -> after.elements.none { it.id == element.id } }

    // Each moved one now stands where something that held it stood: further out, or where a dissolved element was.
    fun outward(was: ElementId?, now: ElementId?) = was != null && (now == null || now in before.ancestors(was))
    val out = movedFeatures.all { outward(before.feature(it.id).element, it.element) } &&
        movedElements.all { element -> outward(before.element(element.id).parent, element.parent) }
    val lifted = movedFeatures.filter { feature -> gone.none { it.id == before.feature(feature.id).element } }.map { it.name } +
        movedElements.filter { element -> gone.none { it.id == before.element(element.id).parent } }.map { it.name }
    val named = gone.map { it.name } + lifted
    return named.takeIf { out && it.isNotEmpty() }?.let { "Ungroup ${it.singleOrNull() ?: it.size}" }
}

/**
 * A change only to where elements and volumes stand, a drag in the list's: one moved to another level is named for that
 * move, else the one whose place among the rest changed is reordered.
 */
private fun orderChange(before: Part, after: Part): String? {
    fun placeless(part: Part) = part.copy(
        features = part.features.map { it.copy(priority = 0, element = null) },
        elements = part.elements.map { it.copy(priority = 0, parent = null) },
    )
    if (before == after || placeless(before) != placeless(after)) return null
    val features = after.features.mapNotNull { new -> before.featureOrNull(new.id)?.let { it to new } }
    val elements = after.elements.mapNotNull { new -> before.elements.firstOrNull { it.id == new.id }?.let { it to new } }
    val moves = features.filter { (old, new) -> old.element != new.element }.map { (old, new) ->
        move(new.name, old.element, new.element, after.elements)
    } + elements.filter { (old, new) -> old.parent != new.parent }.map { (old, new) ->
        move(new.name, old.parent, new.parent, after.elements)
    }
    if (moves.isNotEmpty()) return moves.singleOrNull() ?: "Move ${moves.size} elements and volumes"
    val old = ranked(before)
    val new = ranked(after)
    // What moved is what, taken out, leaves the rest in the same order; two neighbours that swapped both do.
    val moved = old.filter { name -> old - name == new - name }
    return when (moved.size) {
        1 -> "Reorder ${moved.single()}"
        2 -> "Reorder ${moved.first()} and ${moved.last()}"
        else -> "Reorder"
    }
}

/** [part]'s elements and volumes by name, ranked as the evaluator breaks ties: lower priority, elements first, then id. */
private fun ranked(part: Part): List<String> {
    val elements = part.elements.map { Triple(it.priority, "0${it.id.value}", it.name) }
    val features = part.features.map { Triple(it.priority, "1${it.id.value}", it.name) }
    return (elements + features).sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/** A move of [name] from the element [from] to [to], either the part's own level where null, named by [elements]. */
private fun move(name: String, from: ElementId?, to: ElementId?, elements: List<Element>): String {
    fun named(id: ElementId) = elements.firstOrNull { it.id == id }?.name
    return to?.let(::named)?.let { "Move $name into $it" } ?: from?.let(::named)?.let { "Move $name out of $it" } ?: "Move $name"
}

private const val CHANGE = "Change"
