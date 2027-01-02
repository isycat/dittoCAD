package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.jointsAddedSince
import dittocad.model.document.jointsLeftSince
import dittocad.model.document.placedSince
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.changedFrom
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
internal fun Document.partsReachedSince(before: Document?, tally: Tally = Tally()): Set<PartId>? {
    if (before === this) return emptySet()
    if (before == null) return null
    val placed = placedSince(before) ?: return null
    if (parts.size != before.parts.size) return partsComeOrGoneSince(before, placed, tally)
    // Everything but the parts and places as it was: compared field by field, each list the very same one where it is unchanged.
    if (copy(parts = before.parts, places = before.places) != before) return null
    val edited = readingPlaced(placed)
    for (id in partsEditedSince(before, tally) ?: return null) {
        val (part, was) = partsById.getValue(id) to before.partsById.getValue(id)
        edited += id
        // Whether a source is made as its features make it, and shown so, rests on the parts linked to it.
        if (was.link != null) edited += before.sourceOf(id)
        if (part.link != null) edited += sourceOf(id)
        listOfNotNull(was.link?.source, part.link?.source).forEach { edited += it }
    }
    return if (edited.isEmpty()) emptySet() else reachedFrom(edited, tally)
}

/** Parts gone over to find which an edit reaches: work, counted. */
internal class Tally {
    var parts = 0
}

/**
 * The parts edited in their places since [before], as many as there were, each keeping its id: found from the parts by
 * id ([changedFrom]) where the parts stand in their places as they did, never by going through every part; else by
 * going through them. Null where a part's id changed.
 */
private fun Document.partsEditedSince(before: Document, tally: Tally): List<PartId>? {
    val changed = if (partPlaces === before.partPlaces) partsById.changedFrom(before.partsById) else null
    if (changed != null) {
        tally.parts += changed.size
        return changed.filter { partsById[it] !== before.partsById[it] }
    }
    tally.parts += parts.size
    val edited = ArrayList<PartId>()
    for (index in parts.indices) {
        val (part, was) = parts[index] to before.parts[index]
        if (part === was) continue
        if (part.id != was.id) return null
        edited += part.id
    }
    return edited
}

/**
 * [partsReachedSince] where parts were added to [before] or taken from it, [placed] those placed elsewhere: the parts
 * changed, added and taken away, as the parts by id say from what [before]'s held ([changedFrom]), never found by
 * going through every part, and what they reach: a part's colour is its id's ([colourOf]), so the parts after one taken
 * away or put among them are as they were. The joints may have lost those of the parts taken away; null where anything else but the parts, their
 * places and the next part's number differs, or the parts by id cannot say what changed.
 */
private fun Document.partsComeOrGoneSince(before: Document, placed: Set<PartId>, tally: Tally): Set<PartId>? {
    if (partPlaces.size != parts.size || before.partPlaces.size != before.parts.size) return null
    val changed = partsById.changedFrom(before.partsById) ?: return null
    val rest = copy(
        parts = before.parts,
        places = before.places,
        nextPart = before.nextPart,
        joints = before.joints,
        assemblies = before.assemblies,
        nextAssembly = before.nextAssembly,
    )
    if (rest != before || !assemblies.after(before.assemblies)) return null
    val gone = changed.filterTo(HashSet()) { it !in partsById }
    val came = changed.filterTo(HashSet()) { it !in before.partsById }
    // The joints as they were, less those of the parts taken away, or with joints between parts come added after them.
    val added = joints.subList(before.joints.size.coerceAtMost(joints.size), joints.size)
    val joined = jointsAddedSince(before) && added.all { it.a.part in came && it.b.part in came }
    if (!joined && !jointsLeftSince(before, gone)) return null
    val edited = readingPlaced(placed)
    for (id in changed) edited += changedWithSources(before, id)
    tally.parts += changed.size
    return if (edited.isEmpty()) emptySet() else reachedFrom(edited, tally)
}

/** Whether this list is [before], or [before] with more after it: assemblies or joints added, the rest as they were. */
private fun <T> List<T>.after(before: List<T>): Boolean = this === before || (size >= before.size && subList(0, before.size) == before)

/** [id], where [before]'s part of it is not this document's, with the sources either is linked to; none where it is. */
private fun Document.changedWithSources(before: Document, id: PartId): List<PartId> {
    val (was, part) = before.partsById[id] to partsById[id]
    if (part === was) return emptyList()
    return listOf(id) + listOfNotNull(
        was?.link?.let { before.sourceOf(id) },
        part?.link?.let { sourceOf(id) },
        was?.link?.source,
        part?.link?.source,
    )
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
internal fun Document.reachedFrom(from: Set<PartId>, tally: Tally = Tally()): Set<PartId> {
    val reached = LinkedHashSet(from)
    val asked = ArrayDeque(from)
    while (asked.isNotEmpty()) {
        val at = asked.removeFirst()
        tally.parts++
        for (part in linkedTo[at].orEmpty()) if (reached.add(part)) asked += part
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
    /** How many parts were gone over to find which the edit reaches: work, counted. */
    val goneOver: Int = 0,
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
    val tally = Tally()
    val reached =
        partsReachedSince(previous.document, tally)?.let { if (dragging || previous.atRest) it else it + previous.unsettled } ?: return null
    val once = Remaking(this, previous, make).made(reached, null, emptyMap())
    val placing = JointPlacing.of(this, { once.resultOf(it)?.evaluation ?: none }, previous.placing, writes, reached)
    val placed = jointPlacedRead(placing.joined.placements) ?: return once.carried(placing, tally.parts)
    val remade = reachedFrom(reached + partsReadingOthers, tally)
    val again = Remaking(this, previous, make).made(remade, placed, once.made)
    return again.carried(JointPlacing.of(this, { again.resultOf(it)?.evaluation ?: none }, placing, writes, remade), tally.parts)
}

/** The parts [reached] of [document] made again from [previous] by [make], each other part's result carried on. */
private class Remaking(private val document: Document, private val previous: Evaluated, private val make: PartMaker) {
    val made = LinkedHashMap<PartId, Session.PartResult?>()
    private val mirrored = LinkedHashMap<PartId, Session.PartResult?>()
    private val parts = LinkedHashMap<PartId, Session.PartResult?>()

    /** What [part]'s result is now: made again, or as it was. */
    fun resultOf(part: PartId): Session.PartResult? = when {
        part in parts -> parts[part]
        part in document.partsById -> previous.resultOf(part)
        else -> null
    }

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

    /** What was made, carried on from [previous]'s with only the parts made again changed, and placed by [placing]; [goneOver] parts gone over to find them. */
    fun carried(placing: JointPlacing, goneOver: Int) =
        PartsMade(previous.made.edited(made), previous.mirrored.edited(mirrored), previous.parts.edited(parts), placing, goneOver)
}
