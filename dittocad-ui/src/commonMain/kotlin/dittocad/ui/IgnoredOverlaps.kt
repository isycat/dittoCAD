package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Clash

/** How many clashes are not warned of because a part of each has its overlaps ignored. */
internal fun Session.ignoredClashes(): Int =
    if (gesturing || document.parts.size < 2) 0 else clashing?.clashes.orEmpty().count { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }

/**
 * Whether [part]'s overlaps with other parts are ignored: its own setting, or its source's where it is an instance, or
 * that of an assembly it is in, at any depth (owner report 624).
 */
internal fun Session.ignoresOverlaps(part: PartId): Boolean = document.parts.firstOrNull { it.id == part }?.let { shown ->
    val own = shown.link?.source?.let { source -> document.parts.firstOrNull { it.id == source } }?.ignoreOverlaps ?: shown.ignoreOverlaps
    own || ignoringAssemblyOf(part) != null
} == true

/** The outermost assembly [part] is in, at any depth, whose overlaps are ignored; null where none is. */
internal fun Session.ignoringAssemblyOf(part: PartId): AssemblyId? =
    document.parts.firstOrNull { it.id == part }?.assembly?.let { ignoringAssemblyAbove(it) }

/** The outermost of [assembly] and the assemblies it is in whose overlaps are ignored; null where none is. */
internal fun Session.ignoringAssemblyAbove(assembly: AssemblyId): AssemblyId? {
    val byId = document.assemblies.associateBy { it.id }
    val chain = generateSequence(assembly) { byId[it]?.parent }.take(byId.size + 1)
    return chain.lastOrNull { byId[it]?.ignoreOverlaps == true }
}

/** Sets whether every part in [assembly], at any depth, has its overlaps ignored, as one step. */
internal fun Session.ignoreOverlaps(assembly: AssemblyId, ignored: Boolean) = changeDocument(
    document.copy(assemblies = document.assemblies.map { if (it.id == assembly) it.copy(ignoreOverlaps = ignored) else it }),
)

/** The overlaps not warned of because they are no thicker than the document's overlap warning threshold, largest first. */
internal fun Session.thinnerOverlaps(): List<Clash> = if (gesturing || document.parts.size < 2) {
    emptyList()
} else {
    clashing?.thinner.orEmpty().filterNot { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }.sortedByDescending { it.volume }
}

/** How many overlaps are not warned of because they are no thicker than the document's overlap warning threshold. */
internal fun Session.thinnerClashes(): Int = thinnerOverlaps().size

/** Sets the document's overlap warning threshold to the length [written], as one step. */
internal fun Session.setOverlapThreshold(written: String) {
    if (written != document.overlapThreshold) changeDocument(document.copy(overlapThreshold = written))
}

/** Sets whether [part]'s overlaps with other parts are ignored, as one step: "Ignore overlaps of Spring". */
internal fun Session.ignoreOverlaps(part: PartId, ignored: Boolean) =
    changeDocument(document.updatingPart(part) { it.copy(ignoreOverlaps = ignored) })
