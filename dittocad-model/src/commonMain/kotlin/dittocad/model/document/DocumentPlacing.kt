package dittocad.model.document

import dittocad.model.evaluation.appending
import dittocad.model.evaluation.changedFrom
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.setting

/**
 * The document with each part of [moved] placed as it says: a part placed already has its place changed where it
 * stands among [places], one not placed yet has its place added after them. Costs what it changes: [places],
 * [placesByPart] and where each place stands are carried on, never made again, where no part has two places.
 */
fun Document.placing(moved: Collection<PartPlace>): Document {
    if (moved.isEmpty()) return this
    if (placeIndex.size != places.size) {
        val parts = moved.mapTo(LinkedHashSet()) { it.part }
        return copy(places = places.filterNot { it.part in parts } + moved)
    }
    var list: List<PartPlace> = places
    val added = ArrayList<PartPlace>()
    for (place in moved) {
        val at = placeIndex[place.part]
        if (at == null) added += place else list = list.setting(at, place)
    }
    val byPart = placesByPart.edited(moved.associateBy { it.part })
    var index = placeIndex
    added.forEachIndexed { n, place -> index = index.withPlace(place.part, list.size + n) }
    return copy(places = added.fold(list) { all, place -> all.appending(place) }).also { placed ->
        placed.placesByPartCarried = byPart
        placed.placeIndexCarried = index
        carryPartsTo(placed)
    }
}

/**
 * The parts placed otherwise than in [before], where this document's places are [before]'s with only theirs changed
 * by one [placing]; null where that is not known, when any may be.
 */
fun Document.placedSince(before: Document): Set<PartId>? = when {
    places === before.places -> emptySet()
    else -> placesByPart.changedFrom(before.placesByPart)
}

/**
 * Whether this document's joints are [before]'s with only the joints of some of the parts [gone] taken out: the very
 * same list, or one [removingPart] said so of, never found by going through the joints; else they are compared.
 */
fun Document.jointsLeftSince(before: Document, gone: Set<PartId>): Boolean = joints === before.joints ||
    jointsTaken?.let { it.from === before.joints && it.left === joints && it.parts.all(gone::contains) } == true ||
    joints == before.joints.filterNot { it.a.part in gone || it.b.part in gone }

/**
 * Whether this document's joints are [before]'s with more after them: the very same list, or one [joining] said so of,
 * never found by going through the joints; else they are compared.
 */
fun Document.jointsAddedSince(before: Document): Boolean = joints === before.joints ||
    jointsAddedTo?.let { (was, now) -> was === before.joints && now === joints } == true ||
    (joints.size >= before.joints.size && joints.subList(0, before.joints.size) == before.joints)

/**
 * The document with [added] joined after its joints. Costs what it adds: the parts, their places and the joints by part
 * are carried on, the joints added put in, never found again from every joint and part.
 */
fun Document.joining(added: List<Joint>): Document {
    if (added.isEmpty()) return this
    val next = copy(joints = added.fold(joints) { all, joint -> all.appending(joint) })
    carryPartsTo(next)
    carryPlacesTo(next)
    next.jointsTaken = null
    next.jointsAddedTo = joints to next.joints
    if (jointsFound) {
        val byPart = LinkedHashMap<PartId, MutableList<Int>>()
        added.forEachIndexed { n, joint ->
            listOf(joint.a.part, joint.b.part).distinct().forEach { part -> byPart.getOrPut(part, ::ArrayList) += joints.size + n }
        }
        next.jointsCarried = next.joints to jointsByPart.withPlaces(byPart)
    }
    return next
}

/** Changing a joint leaves part membership and placements intact. */
fun Document.withJoints(now: List<Joint>): Document = when {
    now === joints -> this
    now.size > joints.size && now.subList(0, joints.size) == joints -> joining(now.drop(joints.size))
    else -> copy(joints = now).also { next ->
        carryPartsTo(next)
        carryPlacesTo(next)
        next.jointsCarried = null
        next.jointsTaken = null
        next.jointsAddedTo = null
    }
}

/** Carries to [next], made from this document with its places as they are, its places by part and where each stands. */
internal fun Document.carryPlacesTo(next: Document) {
    next.placesByPartCarried = placesByPart
    next.placeIndexCarried = placeIndex
}

/** What [next], made from this document with its parts and assemblies as they are, finds as this one did. */
internal fun Document.carryPartsTo(next: Document) {
    if (partsMapped) next.partsCarried = partsById
    next.placesCarried = partPlaces
    next.levelsCarried = parametersByLevel
    next.holdingCarried = knownHolding
    carryIndexesTo(next)
}

/** Carries to [next], made from this document, the joints by part, the copies' patterns and the parts linked to each found already. */
internal fun Document.carryIndexesTo(next: Document) {
    if (parts === next.parts) {
        next.boardsCarried = knownBoards
        next.importsCarried = knownImports
    }
    if (jointsFound) next.jointsCarried = joints to jointsByPart
    next.jointsTaken = jointsTaken
    next.jointsAddedTo = jointsAddedTo
    next.patternIndexCarried = patternIndexCarried
    if (copiesFound) next.patternsCarried = patterns to patternOfCopy
    if (linkedFound && partsMapped) next.linkedToCarried = partsById to linkedTo
}
