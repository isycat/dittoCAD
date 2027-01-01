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
import dittocad.model.document.ImageFeature
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.cuts

/**
 * What an edit from [before] to [after] did, in a few words, as Undo and Redo name it: "Set Distance of plate to 25 mm",
 * "Add part Part 2", "Delete through hole". Read from the two documents, so every edit is named the same way wherever
 * it was made; an edit of several things at once is named for what it changed.
 */
fun changeBetween(before: Document, after: Document): String = imagePut(before, after)
    ?: partsChange(before, after)
    ?: parametersChange(before.parameters, after.parameters, Language.spoken.documentParameter())
    ?: settingsChange(before, after)
    ?: CHANGE

/** An image put in a part, where that is the one change: what it lies on. */
private fun imagePut(before: Document, after: Document): String? {
    val (old, new) = before.parts.zip(after.parts).singleOrNull { (old, new) -> old !== new && old != new } ?: return null
    val put = new.features.filter { before.partsById[new.id]?.featureOrNull(it.id) == null }.singleOrNull { it.definition is ImageFeature }
    return put?.takeIf { new.features.size == old.features.size + 1 }?.let { imageLaid(after, new.id, it) }
}

/** A change to the document's own settings: its overlap warning threshold, an assembly's overlaps ignored. */
private fun settingsChange(before: Document, after: Document): String? {
    if (before.overlapThreshold != after.overlapThreshold) return Language.spoken.setOverlapWarningThresholdTo(after.overlapThreshold)
    if (before.ignoreOverlaps !=
        after.ignoreOverlaps
    ) {
        return if (after.ignoreOverlaps) Language.spoken.skipOverlapCheck() else Language.spoken.checkForOverlaps()
    }
    val flipped = after.assemblies.filter { now ->
        before.assembliesById[now.id]?.let {
            it.ignoreOverlaps !=
                now.ignoreOverlaps
        } ==
            true
    }
    return flipped.singleOrNull()?.let { "${if (it.ignoreOverlaps) "Skip" else "Check"} overlaps of ${it.name}" }
        ?: flipped.takeIf {
            it.isNotEmpty()
        }?.let { "${if (it.first().ignoreOverlaps) "Skip" else "Check"} overlaps of ${it.size} assemblies" }
}

private fun partsChange(before: Document, after: Document): String? {
    val olds = before.parts.asReversed().associateBy { it.id }
    val news = after.parts.associateBy { it.id }
    val added = after.parts.filter { it.id !in olds }
    val removed = before.parts.filter { it.id !in news }
    val changed = after.parts.mapNotNull { part -> olds[part.id]?.takeIf { it != part }?.let { it to part } }
    return when {
        added.size == 1 && removed.isEmpty() -> Language.spoken.addPart2(added.single().name)
        removed.size == 1 && added.isEmpty() -> Language.spoken.removePart(removed.single().name)
        added.isNotEmpty() || removed.isNotEmpty() -> Language.spoken.changeTheParts()
        changed.size == 1 -> changed.single().let { (old, new) -> partChange(old, new) ?: "Change ${new.name}" }
        changed.size > 1 -> sameChange(changed) ?: Language.spoken.changeParts(changed.size)
        else -> null
    }
}

/**
 * What one edit did to each of several parts alike, as a setting set on several picked at once: "Skip overlaps on 17
 * parts", "Set material of 3 parts", "Set width on 4 parts"; null where they changed in different ways.
 */
private fun sameChange(changed: List<Pair<Part, Part>>): String? {
    val count = changed.size
    return when {
        changed.all { (old, new) -> old.copy(ignoreOverlaps = new.ignoreOverlaps) == new } ->
            changed.map {
                it.second.ignoreOverlaps
            }.distinct().singleOrNull()?.let { "${if (it) "Skip" else "Check"} overlaps on $count parts" }
        changed.all { (old, new) ->
            old.copy(features = new.features) == new && materialsOnly(old, new)
        } -> Language.spoken.setMaterialOfParts(count)
        changed.all { (old, new) -> old.copy(parameters = new.parameters) == new } ->
            changed.flatMap { (old, new) -> new.parameters.filter { it !in old.parameters }.map { it.name } }.distinct().singleOrNull()
                ?.let { Language.spoken.setOnParts(it, count) }
        else -> null
    }
}

private fun partChange(before: Part, after: Part): String? = orderChange(before, after) ?: regrouped(before, after) ?: when {
    unlinkedIn(before, after) != null -> "Unlink ${unlinkedIn(before, after)}"
    before.name != after.name -> Language.spoken.renameTo(before.name, after.name)
    materialsOnly(before, after) -> materialChange(before, after)
    before.ignoreOverlaps != after.ignoreOverlaps -> "${if (after.ignoreOverlaps) "Skip" else "Check"} overlaps of ${after.name}"
    before.parameters != after.parameters -> parametersChange(before.parameters, after.parameters, "parameter")
    before.elements != after.elements && before.features == after.features -> elementsChange(before.elements, after.elements)
    else -> featuresChange(before, after)
}

/** Whether [after] changes nothing of [before] but the materials of features that were there. */
private fun materialsOnly(before: Part, after: Part): Boolean =
    before.features.size == after.features.size && before.features.zip(after.features).any { (old, new) -> old.material != new.material } &&
        before.features.zip(after.features).all { (old, new) -> old.copy(material = new.material) == new } &&
        before.copy(features = after.features) == after

/** The materials [after] set: of the one volume's feature, or of the part where several. */
private fun materialChange(before: Part, after: Part): String =
    before.features.zip(after.features).filter { (old, new) -> old.material != new.material }.let { changed ->
        Language.spoken.setMaterialOf(changed.singleOrNull()?.second?.name ?: after.name)
    }

/** A change to the parameters, [what] they are: one added, removed or set. */
private fun parametersChange(before: List<Parameter>, after: List<Parameter>, what: String): String? {
    if (before == after) return null
    val added = after.filter { parameter -> before.none { it.name == parameter.name } }
    val removed = before.filter { parameter -> after.none { it.name == parameter.name } }
    val set = after.filter { parameter -> before.any { it.name == parameter.name && it.expression != parameter.expression } }
    return when {
        added.size == 1 && removed.isEmpty() && set.isEmpty() -> added.single().let { Language.spoken.add2(what, it.name, it.expression) }
        removed.size == 1 && added.isEmpty() && set.isEmpty() -> "Remove $what ${removed.single().name}"
        set.size == 1 && added.isEmpty() && removed.isEmpty() -> set.single().let { Language.spoken.setTo(it.name, it.expression) }
        else -> Language.spoken.changeS(what)
    }
}

/** The name of the one instance [after] unlinked of [before]'s, or the copies it unlinked of one pattern, where it did. */
private fun unlinkedIn(before: Part, after: Part): String? =
    after.elements.filter { it.link == null && before.elementsById[it.id]?.link != null }.singleOrNull()?.name
        ?: unlinkedCopies(before, after)

/** The copies [after] unlinked of one pattern of [before]'s: "copy 3 of row", or "4 copies of row". */
private fun unlinkedCopies(before: Part, after: Part): String? {
    val grown = after.features.mapNotNull { feature ->
        val now = (feature.definition as? PatternFeature)?.unlinked.orEmpty()
        val was = (before.featureOrNull(feature.id)?.definition as? PatternFeature)?.unlinked.orEmpty()
        (now - was.toSet()).takeIf { it.isNotEmpty() }?.let { feature.name to it }
    }
    val (name, places) = grown.singleOrNull() ?: return null
    return if (places.size == 1) Language.spoken.copyOf(places.single(), name) else Language.spoken.copiesOf(places.size, name)
}

private fun elementsChange(before: List<Element>, after: List<Element>): String {
    val olds = before.asReversed().associateBy { it.id }
    val news = after.associateBy { it.id }
    val added = after.filter { it.id !in olds }
    val removed = before.filter { it.id !in news }
    val renamed = after.mapNotNull { element -> olds[element.id]?.takeIf { it.name != element.name }?.let { it to element } }
    val moved = after.mapNotNull { element -> olds[element.id]?.takeIf { it.parent != element.parent }?.let { it to element } }
    val placed = after.filter { element -> olds[element.id]?.let { it.origin != element.origin } == true }
    val turned = after.filter { element -> olds[element.id]?.let { it.link != element.link } == true }
    return when {
        added.size == 1 && removed.isEmpty() -> "Add ${added.single().name}"
        removed.size == 1 && added.isEmpty() -> "Delete ${removed.single().name}"
        renamed.size == 1 -> renamed.single().let { (old, new) -> Language.spoken.renameTo2(old.name, new.name) }
        moved.size == 1 -> moved.single().let { (old, new) -> move(new.name, old.parent, new.parent, after.associateBy { it.id }) }
        placed.size == 1 -> "Move ${placed.single().name}"
        turned.size == 1 -> "Turn ${turned.single().name}"
        else -> switchChange(olds, after)
    }
}

/** An element's switch turned: its Combine children, its Lock contents, or its lock (regression case 487); or what its volume does set. */
private fun switchChange(olds: Map<ElementId, Element>, after: List<Element>): String {
    val switched = after.filter { element -> olds[element.id]?.let { it.joined != element.joined } == true }
    val locked = after.filter { element -> olds[element.id]?.let { it.locked != element.locked } == true }
    val contents = after.filter { element -> olds[element.id]?.let { it.contentsLocked != element.contentsLocked } == true }
    val acting = after.mapNotNull { element -> olds[element.id]?.takeIf { it.operation != element.operation }?.let { it to element } }
    return when {
        acting.size == 1 -> acting.single().let { (old, new) -> operationChange(old.operation, new.operation, new.name) }
        switched.size == 1 -> switched.single().let { "Turn Combine children ${if (it.joined) "on" else "off"} for ${it.name}" }
        contents.size == 1 -> contents.single().let { "Turn Lock contents ${if (it.contentsLocked) "on" else "off"} for ${it.name}" }
        locked.size == 1 -> locked.single().let { "${if (it.locked) LOCK_TITLE else UNLOCK_TITLE} ${it.name}" }
        else -> Language.spoken.changeElements()
    }
}

private fun featuresChange(before: Part, after: Part): String? {
    val added = after.features.filter { before.featureOrNull(it.id) == null }
    val removed = before.features.filter { after.featureOrNull(it.id) == null }
    val changed = after.features.mapNotNull { feature -> before.featureOrNull(feature.id)?.takeIf { it != feature }?.let { it to feature } }
    val madeElement = after.elements.filter { before.elementsById[it.id] == null }
    return when {
        added.size == 1 && removed.isEmpty() -> faceMoveChange(after, added.single()) ?: "Add ${added.single().name}"
        removed.isNotEmpty() && added.isEmpty() -> removed.singleOrNull()?.let { "Delete ${it.name}" }
            ?: Language.spoken.deleteVolumes(removed.size)
        madeElement.size == 1 && changed.size == 1 -> Language.spoken.makeAnElementOf(changed.single().second.name)
        changed.size == 1 -> changed.single().let { (old, new) ->
            when {
                old.element != new.element -> move(new.name, old.element, new.element, after.elementsById)
                old.definition != new.definition -> faceMoveChange(after, new) ?: featureChange(old, new)
                else -> featureChange(old, new)
            }
        }
        changed.size > 1 -> suppressedAll(changed) ?: Language.spoken.changeVolumes(changed.size)
        else -> null
    }
}

/** Several features suppressed together, or unsuppressed together, and nothing else: "Suppress 4 elements"; null else. */
private fun suppressedAll(changed: List<Pair<Feature, Feature>>): String? =
    changed.takeIf { all -> all.all { (old, new) -> old.copy(suppressed = new.suppressed) == new } }
        ?.map { it.second.suppressed }?.distinct()?.singleOrNull()
        ?.let { "${if (it) SUPPRESS else UNSUPPRESS} ${changed.size} elements" }

/** A face move's edit, named for what it makes of its face: "Extend top of plate", "Cut top of plate"; null for any other. */
private fun faceMoveChange(part: Part, feature: Feature): String? = (feature.definition as? FaceMoveFeature)?.let {
    "${if (it.cuts) "Cut" else "Extend"} ${Names.ofFace(part, it.face.value)}" +
        if (it.others.isEmpty()) "" else " and ${it.others.size} more"
}

private fun featureChange(before: Feature, after: Feature): String {
    val name = after.name
    return when {
        before.name != after.name -> Language.spoken.renameTo(before.name, after.name)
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
            else -> Language.spoken.editTheCodeOf(name)
        }
    before is SketchFeature && after is SketchFeature -> "Edit $name"
    before is ImageFeature && after is ImageFeature && before.size != after.size ->
        if (after.width.isBlank()) Language.spoken.setHeightOfTo(name, after.height) else Language.spoken.setWidthOfTo(name, after.width)
    else -> "Change $name"
}

private fun extrudeChange(before: ExtrudeFeature, after: ExtrudeFeature, name: String): String = when {
    before.distance != after.distance -> Language.spoken.setDistanceOfTo(name, after.distance)
    before.profile != after.profile -> profileChange(before.profile, after.profile, name)
    before.operation != after.operation -> operationChange(before.operation, after.operation, name)
    before.extent != after.extent -> when (val extent = after.extent) {
        Extent.Distance -> Language.spoken.runItsDistance(name)
        is Extent.ThroughAll -> Language.spoken.runWithoutEnd(name)
        is Extent.UpTo -> Language.spoken.runUpToAPlane(name)
        is Extent.UpToFace -> Language.spoken.runUpToAFace(name)
        is Extent.UpToFixed -> Language.spoken.runUpToAFixedPlane(name)
    }
    before.plane != after.plane -> Language.spoken.putOn(name, after.plane)
    before.origin != after.origin -> "Move $name"
    else -> "Change $name"
}

private fun polygonChange(before: ProfileDefinition.Polygon, after: ProfileDefinition.Polygon, name: String): String = when {
    before.radius != after.radius -> Language.spoken.setRadiusOfTo(name, after.radius)
    before.sides != after.sides -> Language.spoken.setSidesOfTo(name, after.sides)
    before.angle != after.angle -> Language.spoken.setAngleOfTo(name, after.angle)
    before.regular != after.regular -> if (after.regular) {
        Language.spoken.makeRegular(
            name,
        )
    } else {
        Language.spoken.removeTheRegularConstraintOf(name)
    }
    else -> after.walls.indices.firstOrNull { before.walls[it] != after.walls[it] }
        ?.let { Language.spoken.moveWallOfTo(it + 1, name, after.walls[it]) } ?: "Change $name"
}

private fun profileChange(before: ProfileDefinition, after: ProfileDefinition, name: String): String = when {
    before is ProfileDefinition.Rectangle && after is ProfileDefinition.Rectangle && before.width != after.width ->
        Language.spoken.setWidthOfTo(name, after.width)
    before is ProfileDefinition.Rectangle && after is ProfileDefinition.Rectangle -> Language.spoken.setHeightOfTo(name, after.height)
    before is ProfileDefinition.Circle && after is ProfileDefinition.Circle -> Language.spoken.setRadiusOfTo(name, after.radius)
    before is ProfileDefinition.Polygon && after is ProfileDefinition.Polygon -> polygonChange(before, after, name)
    after is ProfileDefinition.Circle -> Language.spoken.makeRound(name)
    after is ProfileDefinition.Polygon -> Language.spoken.makeAPolygon(name)
    after is ProfileDefinition.Rectangle -> Language.spoken.makeARectangle(name)
    else -> Language.spoken.changeTheProfileOf(name)
}

private fun operationChange(before: Operation, after: Operation, name: String): String = when {
    before::class == after::class -> Language.spoken.changeWhatActsOn(name)
    after is Operation.NewBody -> Language.spoken.makeAVolumeOfItsOwn(name)
    after is Operation.Cut -> Language.spoken.makeACut(name)
    after is Operation.Add -> Language.spoken.makeAnAdd(name)
    else -> Language.spoken.makeAnIntersection(name)
}

/**
 * A grouping or an ungrouping (regression case 323): "Group into element 1", "Ungroup boss", "Ungroup 3". Nothing but where
 * elements and volumes stand changed, with one element made that everything moved went into, or every one moved going
 * further out, and any element gone dissolved.
 */
private fun regrouped(before: Part, after: Part): String? {
    if (before.features.map { it.id }.toSet() != after.features.map { it.id }.toSet()) return null
    val made = after.elements.filter { before.elementsById[it.id] == null }
    val movedFeatures = after.features.filter { feature -> before.feature(feature.id).element != feature.element }
    val movedElements = after.elements.filter { element -> before.elementsById[element.id]?.let { it.parent != element.parent } == true }
    return when {
        made.isEmpty() -> ungrouped(before, after, movedFeatures, movedElements)
        else -> made.singleOrNull()?.takeIf { group ->
            after.elements.size == before.elements.size + 1 && (movedFeatures + movedElements).isNotEmpty() &&
                movedFeatures.all { it.element == group.id } && movedElements.all { it.parent == group.id }
        }?.let { Language.spoken.groupInto(it.name) }
    }
}

/** An ungrouping: elements dissolved and volumes and elements carried further out, nothing made. */
private fun ungrouped(before: Part, after: Part, movedFeatures: List<Feature>, movedElements: List<Element>): String? {
    val gone = before.elements.filter { after.elementsById[it.id] == null }
    val goneIds = gone.mapTo(HashSet()) { it.id }

    // Each moved one now stands where something that held it stood: further out, or where a dissolved element was.
    fun outward(was: ElementId?, now: ElementId?) = was != null && (now == null || now in before.ancestors(was))
    val out = movedFeatures.all { outward(before.feature(it.id).element, it.element) } &&
        movedElements.all { element -> outward(before.element(element.id).parent, element.parent) }
    val lifted = movedFeatures.filter { before.feature(it.id).element !in goneIds }.map { it.name } +
        movedElements.filter { before.element(it.id).parent !in goneIds }.map { it.name }
    val named = gone.map { it.name } + lifted
    return named.takeIf { out && it.isNotEmpty() }?.let { "Ungroup ${it.singleOrNull() ?: it.size}" }
}

/**
 * A change only to where elements and volumes stand, a drag in the list's: one moved to another level is named for that
 * move, else the one whose place among the rest changed is reordered.
 */
private fun orderChange(before: Part, after: Part): String? {
    if (before == after || !onlyPlacesDiffer(before, after)) return null
    val features = after.features.mapNotNull { new -> before.featureOrNull(new.id)?.let { it to new } }
    val elements = after.elements.mapNotNull { new -> before.elementsById[new.id]?.let { it to new } }
    val moves = features.filter { (old, new) -> old.element != new.element }.map { (old, new) ->
        move(new.name, old.element, new.element, after.elementsById)
    } + elements.filter { (old, new) -> old.parent != new.parent }.map { (old, new) ->
        move(new.name, old.parent, new.parent, after.elementsById)
    }
    if (moves.isNotEmpty()) return moves.singleOrNull() ?: Language.spoken.moveElementsAndVolumes(moves.size)
    val old = ranked(before)
    val new = ranked(after)
    // What moved is what was given a priority of its own, where one or two were; else what, taken out, leaves the rest in
    // the same order, as two neighbours that swapped both do.
    val given = features.filter { (old, new) -> old.priority != new.priority }.map { it.second.name } +
        elements.filter { (old, new) -> old.priority != new.priority }.map { it.second.name }
    val moved = given.takeIf { it.size in 1..2 } ?: old.filter { name -> old - name == new - name }
    return when (moved.size) {
        1 -> "Reorder ${moved.single()}"
        2 -> Language.spoken.reorderAnd(moved.first(), moved.last())
        else -> Language.spoken.reorder()
    }
}

/**
 * Whether [before] and [after] differ only in where their elements and volumes stand, their priorities and what holds
 * them: compared pair by pair, those left as they were passing at once, so an edit of one of thousands costs one.
 */
private fun onlyPlacesDiffer(before: Part, after: Part): Boolean =
    before.copy(features = after.features, elements = after.elements) == after &&
        before.features.size == after.features.size && before.elements.size == after.elements.size &&
        before.features.indices.all { at ->
            val (old, new) = before.features[at] to after.features[at]
            old === new || old.copy(priority = 0, element = null) == new.copy(priority = 0, element = null)
        } &&
        before.elements.indices.all { at ->
            val (old, new) = before.elements[at] to after.elements[at]
            old === new || old.copy(priority = 0, parent = null) == new.copy(priority = 0, parent = null)
        }

/** [part]'s elements and volumes by name, ranked as the evaluator breaks ties: lower priority, elements first, then id. */
private fun ranked(part: Part): List<String> {
    val elements = part.elements.map { Triple(it.priority, "0${it.id.value}", it.name) }
    val features = part.features.map { Triple(it.priority, "1${it.id.value}", it.name) }
    return (elements + features).sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/** A move of [name] from the element [from] to [to], either the part's own level where null, named by [elements]. */
private fun move(name: String, from: ElementId?, to: ElementId?, elements: Map<ElementId, Element>): String {
    fun named(id: ElementId) = elements[id]?.name
    return to?.let(::named)?.let { Language.spoken.moveInto(name, it) } ?: from?.let(::named)?.let { Language.spoken.moveOutOf(name, it) }
        ?: "Move $name"
}

private val CHANGE: String get() = Language.spoken.change()
