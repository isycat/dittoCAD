package dittocad.model.document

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
        val parts = moved.mapTo(HashSet()) { it.part }
        return copy(places = places.filterNot { it.part in parts } + moved)
    }
    var list: List<PartPlace> = places
    val added = ArrayList<PartPlace>()
    for (place in moved) {
        val at = placeIndex[place.part]
        if (at == null) added += place else list = list.setting(at, place)
    }
    val byPart = placesByPart.edited(moved.associateBy { it.part })
    val index = if (added.isEmpty()) {
        placeIndex
    } else {
        placeIndex.edited(
            added.withIndex().associate { (n, place) ->
                place.part to
                    list.size + n
            },
        )
    }
    return copy(places = if (added.isEmpty()) list else list + added).also { placed ->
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

/** What [next], made from this document with its parts and assemblies as they are, finds as this one did. */
internal fun Document.carryPartsTo(next: Document) {
    if (partsMapped) next.partsCarried = partsById
    next.placesCarried = partPlaces
    next.levelsCarried = parametersByLevel
    next.holdingCarried = holding
    carryIndexesTo(next)
}

/** Carries to [next], made from this document, the joints by part and the copies' patterns found already. */
internal fun Document.carryIndexesTo(next: Document) {
    if (jointsFound) next.jointsCarried = joints to jointsByPart
    if (copiesFound) next.patternsCarried = patterns to patternOfCopy
}
