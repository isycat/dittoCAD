package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.placedSince
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.jointPlacedRead
import dittocad.model.evaluation.linksAcrossParts
import dittocad.model.evaluation.partsLinkedFrom
import dittocad.model.evaluation.partsReading
import dittocad.model.evaluation.partsReadingOthers
import dittocad.model.evaluation.sourceOf
import dittocad.numbers.Notation

/**
 * Where this document is [before] with only some of its parts edited, each in its place and keeping its id, and some
 * parts placed elsewhere: the parts the edit reaches ([reachedFrom]) from those edited and the sources they were and are
 * linked to, and from the parts whose links across parts read a part placed elsewhere, whose results may differ; none
 * where it is [before]. Null where anything else differs, when any part may read what changed.
 */
internal fun Document.partsReachedSince(before: Document?): Set<PartId>? {
    if (before === this) return emptySet()
    if (before == null || parts.size != before.parts.size) return null
    val placed = placedSince(before) ?: return null
    // Everything but the parts and places as it was: compared field by field, each list the very same one where it is unchanged.
    if (copy(parts = before.parts, places = before.places) != before) return null
    val edited = readingPlaced(placed)
    for (index in parts.indices) {
        val part = parts[index]
        val was = before.parts[index]
        if (part === was) continue
        if (part.id != was.id) return null
        edited += part.id
        // Whether a source is made as its features make it, and shown so, rests on the parts linked to it.
        if (was.link != null) edited += before.sourceOf(was.id)
        if (part.link != null) edited += sourceOf(part.id)
        listOfNotNull(was.link?.source, part.link?.source).forEach { edited += it }
    }
    return if (edited.isEmpty()) emptySet() else reachedFrom(edited)
}

/** The parts whose links across parts read where one of [placed] stands: each linked from another, and those reading each. */
private fun Document.readingPlaced(placed: Set<PartId>): LinkedHashSet<PartId> {
    val reading = LinkedHashSet<PartId>()
    if (placed.isEmpty() || !linksAcrossParts) return reading
    for (part in placed) {
        if (partsLinkedFrom(part).isNotEmpty()) reading += part
        reading += partsReading(part)
    }
    return reading
}

/**
 * [from] and every part whose result reads one of them, in turn: the linked instances of each, which are made from it,
 * mirror images among them, and the parts whose links hold what they hold to places on it ([partsReading]).
 */
internal fun Document.reachedFrom(from: Set<PartId>): Set<PartId> {
    val linked = parts.filter { it.link != null }
    val reached = LinkedHashSet(from)
    val asked = ArrayDeque(from)
    while (asked.isNotEmpty()) {
        val at = asked.removeFirst()
        for (part in linked) if (part.link?.source == at && reached.add(part.id)) asked += part.id
        for (reader in partsReading(at)) if (reached.add(reader)) asked += reader
    }
    return reached
}

/** An evaluation of a document's parts: each made as its features make it, the mirror images, every part's result, and where they are placed. */
internal class PartsMade(
    val made: Map<PartId, Session.PartResult>,
    val mirrored: Map<PartId, Session.PartResult>,
    val parts: Map<PartId, Session.PartResult>,
    val placing: JointPlacing,
)

/**
 * Makes part [part] of the document, by its place among the parts, from what it was [before]: as its features make it,
 * the links across parts it reads fixed as [across] says; or, [reflected], as its source's mirror image.
 */
internal typealias PartMaker = (
    part: IndexedValue<Part>,
    across: Map<SnapLink, SnapLink>,
    before: Session.PartResult?,
    reflected: Boolean,
) -> Session.PartResult

/**
 * This document's parts made, carried on from [previous] where this is its document with only some parts edited: those
 * the edit reaches alone ([partsReachedSince]) are made by [make], each other part's result, as made and with the mirror
 * images, standing as it was, nothing made or looked up for it (change isolation). Where the joints then place a part
 * that links across parts read elsewhere than it is written, the parts reading such links and what they reach are made
 * again so, as a whole evaluation makes every part again ([madeAndPlaced]). The placing reads a part with no result as
 * [none]. Where [previous] was a drag's step and this is not, the parts it left not at rest ([Evaluated.unsettled])
 * are made again with those the edit reaches. Null where anything but the parts changed: then every part is gone through.
 */
internal fun Document.evaluationCarriedOn(
    previous: Evaluated,
    dragging: Boolean,
    none: Evaluation,
    writes: Notation,
    make: PartMaker,
): PartsMade? {
    // At rest after a step of a drag, the parts the drag made, which may be out of their order, are made again too.
    val reached =
        partsReachedSince(previous.document)?.let { if (dragging || previous.atRest) it else it + previous.unsettled } ?: return null
    val once = Remaking(this, previous, make).made(reached, null, emptyMap())
    val placing = JointPlacing.of(this, { once.resultOf(it)?.evaluation ?: none }, previous.placing, writes, reached)
    val placed = jointPlacedRead(placing.joined.placements) ?: return once.carried(placing)
    val remade = reachedFrom(reached + partsReadingOthers)
    val again = Remaking(this, previous, make).made(remade, placed, once.made)
    return again.carried(JointPlacing.of(this, { again.resultOf(it)?.evaluation ?: none }, placing, writes, remade))
}

/** The parts [reached] of [document] made again from [previous] by [make], each other part's result carried on. */
private class Remaking(private val document: Document, private val previous: Evaluated, private val make: PartMaker) {
    val made = LinkedHashMap<PartId, Session.PartResult?>()
    private val mirrored = LinkedHashMap<PartId, Session.PartResult?>()
    private val parts = LinkedHashMap<PartId, Session.PartResult?>()

    /** What [part]'s result is now: made again, or as it was. */
    fun resultOf(part: PartId): Session.PartResult? = if (parts.containsKey(part)) parts[part] else previous.resultOf(part)

    /**
     * Makes the parts [reached] again, those that read links across parts reading them where [placed] puts each part,
     * else where it is written; [first], those of them made so by a first pass, kept where they stand for themselves.
     */
    fun made(reached: Set<PartId>, placed: ((PartId) -> Transform)?, first: Map<PartId, Session.PartResult?>): Remaking = also {
        val images = ArrayList<IndexedValue<Part>>()
        val reachedParts = ArrayList<IndexedValue<Part>>()
        for (index in placesOf(reached)) {
            val part = document.parts[index]
            if (document.isMirrorImage(part.id)) images += IndexedValue(index, part) else reachedParts += IndexedValue(index, part)
        }
        // A source is made as its features make it where a part not a mirror image is made from it: it, or an instance.
        val shownAsMade = reachedParts.mapTo(HashSet()) { document.sourceOf(it.value.id) }
        val making = reachedParts.filter { it.value.link == null && it.value.id in shownAsMade }
        val madeNow = document.madeInLinkOrder(making, placed, ::resultOf) { indexed, across, so ->
            val id = indexed.value.id
            make(indexed, across, so[id] ?: first[id] ?: previous.resultOf(id), false)
        }
        for (id in reached) {
            made[id] = madeNow[id]
            mirrored[id] = null
        }
        for (image in images) mirrored[image.value.id] = make(image, emptyMap(), previous.resultOf(image.value.id), true)
        for (id in reached) parts[id] = mirrored[id] ?: madeOf(document.sourceOf(id))
    }

    // The places among the document's parts of the parts [reached], in order: found by id where no two parts share one.
    private fun placesOf(reached: Set<PartId>): List<Int> {
        if (reached.isEmpty()) return emptyList()
        val byId = document.partPlaces
        if (byId.size == document.parts.size) return reached.mapNotNull(byId::get).sorted()
        val texts = reached.mapTo(HashSet()) { it.value }
        return document.parts.indices.filter { document.parts[it].id.value in texts }
    }

    // What [source] is made as now: made again here, or as it was made.
    private fun madeOf(source: PartId): Session.PartResult? = if (made.containsKey(source)) made[source] else previous.made[source]

    /** What was made, carried on from [previous]'s with only the parts made again changed, and placed by [placing]. */
    fun carried(placing: JointPlacing) =
        PartsMade(previous.made.edited(made), previous.mirrored.edited(mirrored), previous.parts.edited(parts), placing)
}
