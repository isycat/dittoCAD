package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.jointPlacedRead
import dittocad.model.evaluation.linksAcross
import dittocad.model.evaluation.linksAcrossParts
import dittocad.model.evaluation.partsLinkedFrom
import dittocad.model.evaluation.sourceOf
import dittocad.numbers.Notation

/*
 * Links between parts (CON-08; Model: links): a part whose links hold what it holds to places on other parts is evaluated
 * after them, so its evaluation reads those places where they are now and solves the links as it goes.
 */

/**
 * [parts] in the order they are made: each after the parts its links to other parts read, as far as it can be; parts
 * whose links read each other in their order in the document.
 */
internal fun Document.inLinkOrder(parts: List<IndexedValue<Part>>): List<IndexedValue<Part>> {
    if (!linksAcrossParts) return parts
    val pending = parts.toMutableList()
    val ordered = ArrayList<IndexedValue<Part>>(parts.size)
    while (pending.isNotEmpty()) {
        val waiting = pending.mapTo(HashSet()) { it.value.id }
        val ready = pending.filter { part -> partsLinkedFrom(part.value.id).none { it != part.value.id && it in waiting } }
            .ifEmpty { pending.toList() }
        ordered += ready
        pending -= ready.toSet()
    }
    return ordered
}

/** The links holding what [part] holds as its evaluation reads them: those to other parts as [across] fixes them. */
internal fun Document.linksReadBy(part: PartId, across: Map<SnapLink, SnapLink>): List<SnapLink> =
    snapLinks.filter { it.handle.part == part }.let { links -> if (across.isEmpty()) links else links.map { across[it] ?: it } }

/**
 * Each of [parts], in link order ([inLinkOrder]), as [make] makes it with the links to other parts its evaluation reads
 * (read where [placed] puts each part, else where it is written) and what is made so far, a part not among them as
 * [beside] has it; a part whose links read one not made yet is made again once the others are, once for each such part,
 * so each reads the other where it stands.
 */
internal fun Document.madeInLinkOrder(
    parts: List<IndexedValue<Part>>,
    placed: ((PartId) -> Transform)?,
    beside: ((PartId) -> Session.PartResult?)? = null,
    make: (IndexedValue<Part>, Map<SnapLink, SnapLink>, Map<PartId, Session.PartResult>) -> Session.PartResult,
): Map<PartId, Session.PartResult> {
    val made = LinkedHashMap<PartId, Session.PartResult>()
    if (!linksAcrossParts) {
        for (part in parts) made[part.value.id] = make(part, emptyMap(), made)
        return made
    }
    // Where only some parts are made ([beside]), a part they read that is not among them stands as it was made.
    val among = beside?.let { parts.mapTo(HashSet()) { it.value.id } }
    val readingAhead = ArrayList<IndexedValue<Part>>()
    // Whether [other], a part linked from [id], is made later among the parts made.
    val ahead = { id: PartId, other: PartId -> other != id && other !in made && (among == null || other in among) }
    val making = { part: IndexedValue<Part> ->
        made[part.value.id] =
            make(part, linksAcross(part.value.id, placed) { made[it]?.evaluation ?: beside?.invoke(it)?.evaluation }, made)
    }
    for (part in inLinkOrder(parts)) {
        val id = part.value.id
        if (partsLinkedFrom(id).any { ahead(id, it) }) readingAhead += part
        making(part)
    }
    repeat(readingAhead.size) { readingAhead.forEach(making) }
    return made
}

/**
 * The parts as [make] makes them, each part's result with the [mirrored] images, and the joints' placing of them ([none]
 * standing for a part not made, [before] the placing kept where what it reads is the same). Links to parts the joints
 * place read them where the joints put them: where those stand elsewhere than written, the parts are made again so.
 */
internal fun Document.madeAndPlaced(
    mirrored: Map<PartId, Session.PartResult>,
    none: Evaluation,
    before: JointPlacing?,
    shown: Notation,
    make: (((PartId) -> Transform)?, Map<PartId, Session.PartResult>) -> Map<PartId, Session.PartResult>,
): Triple<Map<PartId, Session.PartResult>, Map<PartId, Session.PartResult>, JointPlacing> {
    val made = make(null, emptyMap())
    val parts = resultsOf(made, mirrored)
    val placing = JointPlacing.of(this, { id -> parts[id]?.evaluation ?: none }, before, shown)
    val placed = jointPlacedRead(placing.joined.placements) ?: return Triple(made, parts, placing)
    val again = make(placed, made)
    val partsAgain = resultsOf(again, mirrored)
    return Triple(again, partsAgain, JointPlacing.of(this, { id -> partsAgain[id]?.evaluation ?: none }, placing, shown))
}

/** Each part of this document's result: a mirror image's from [mirrored], any other its source's from [made]. */
private fun Document.resultsOf(made: Map<PartId, Session.PartResult>, mirrored: Map<PartId, Session.PartResult>) =
    parts.mapNotNull { part -> (mirrored[part.id] ?: made[sourceOf(part.id)])?.let { part.id to it } }.toMap()
