package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collision

/**
 * Whether [part]'s overlaps with other parts are ignored: its own setting, or its source's where it is an instance, or
 * that of an assembly it is in, at any depth (regression case 624).
 */
internal fun Session.ignoresOverlaps(part: PartId): Boolean = document.partsById[part]?.let { shown ->
    val own = shown.link?.source?.let { source -> document.partsById[source] }?.ignoreOverlaps ?: shown.ignoreOverlaps
    own || ignoringAssemblyOf(part) != null
} == true

/** The outermost assembly [part] is in, at any depth, whose overlaps are ignored; null where none is. */
internal fun Session.ignoringAssemblyOf(part: PartId): AssemblyId? = document.partsById[part]?.assembly?.let { ignoringAssemblyAbove(it) }

/** The outermost of [assembly] and the assemblies it is in whose overlaps are ignored; null where none is. */
internal fun Session.ignoringAssemblyAbove(assembly: AssemblyId): AssemblyId? {
    val byId = document.assemblies.associateBy { it.id }
    val chain = generateSequence(assembly) { byId[it]?.parent }.take(byId.size + 1)
    return chain.lastOrNull { byId[it]?.ignoreOverlaps == true }
}

/**
 * Whether the collision search leaves [part] of [document] out: its own switch, or its source's where it is an
 * instance, or that of an assembly it is in, at any depth. A part left out is never boxed, meshed or intersected.
 */
internal fun searchIgnores(document: Document, part: PartId): Boolean = document.partsById[part]?.let { shown ->
    val own = shown.link?.source?.let { source -> document.partsById[source] }?.ignoreOverlaps ?: shown.ignoreOverlaps
    own || shown.assembly?.let { assembly ->
        val byId = document.assembliesById
        generateSequence(assembly) { byId[it]?.parent }.take(byId.size + 1).any { byId[it]?.ignoreOverlaps == true }
    } == true
} == true

/** Sets whether the document's overlaps are looked for, as one step. */
internal fun Session.checkOverlaps(checked: Boolean) {
    if (document.ignoreOverlaps == checked) changeDocument(document.copy(ignoreOverlaps = !checked))
}

/** Sets whether every part in [assembly], at any depth, has its overlaps ignored, as one step. */
internal fun Session.ignoreOverlaps(assembly: AssemblyId, ignored: Boolean) = changeDocument(
    document.copy(assemblies = document.assemblies.map { if (it.id == assembly) it.copy(ignoreOverlaps = ignored) else it }),
)

/** The overlaps not warned of because they are no thicker than the document's overlap warning threshold, largest first. */
internal fun Session.thinnerOverlaps(): List<Collision> = if (gesturing || document.parts.size < 2) {
    emptyList()
} else {
    colliding?.thinner.orEmpty().filterNot { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }.sortedByDescending { it.volume }
}

/** How many overlaps are not warned of because they are no thicker than the document's overlap warning threshold. */
internal fun Session.thinnerCollisions(): Int = thinnerOverlaps().size

/** Sets the document's overlap warning threshold to the length [written], as one step. */
internal fun Session.setOverlapThreshold(written: String) {
    if (written != document.overlapThreshold) changeDocument(document.copy(overlapThreshold = written))
}

/** Sets whether [part]'s overlaps with other parts are ignored, as one step: "Skip overlaps of Spring". */
internal fun Session.ignoreOverlaps(part: PartId, ignored: Boolean) =
    changeDocument(document.updatingPart(part) { it.copy(ignoreOverlaps = ignored) })
