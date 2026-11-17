package dittocad.model.evaluation

import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId

/** Assembly [id] of the document. */
fun Document.assembly(id: AssemblyId): Assembly = assemblies.first { it.id == id }

/** Adds an empty assembly with a new id to [parent], or to the document's own level; returns the document and the id. */
fun Document.addingAssembly(name: String, parent: AssemblyId? = null): Pair<Document, AssemblyId> {
    val id = AssemblyId("A$nextAssembly")
    return copy(assemblies = assemblies + Assembly(id, name, parent), nextAssembly = nextAssembly + 1) to id
}

/** [assembly] and every assembly inside it, however deep. */
fun Document.assembliesWithin(assembly: AssemblyId): Set<AssemblyId> =
    assemblies.filter { it.parent == assembly }.flatMap { assembliesWithin(it.id) }.toSet() + assembly

/** Every part in [assembly], in it or in an assembly inside it, however deep. */
fun Document.partsWithin(assembly: AssemblyId): List<Part> =
    assembliesWithin(assembly).let { inside -> parts.filter { it.assembly in inside } }

/** The assemblies [part] is in, the nearest first; empty for a part of the document's own level. */
fun Document.assembliesHolding(part: PartId): List<AssemblyId> =
    generateSequence(part(part).assembly) { at -> assemblies.firstOrNull { it.id == at }?.parent }.take(assemblies.size + 1).toList()

/**
 * The document without assembly [assembly], what it holds included, however deep: its parts with their joints and
 * places. An instance of it, or of a part in it, is unlinked first, so it keeps what it showed.
 */
fun Document.removingAssembly(assembly: AssemblyId): Document {
    val gone = assembliesWithin(assembly)
    val goneParts = parts.filter { it.assembly in gone }.map { it.id }.toSet()
    // A pattern of what goes is dissolved first, so its copies are unlinked as any instance is.
    val freed = copy(patterns = patterns.filterNot { pattern -> pattern.assemblies.any { it in gone } })
    val kept = freed.assemblies.filter { it.id !in gone && it.link?.source in gone }.fold(freed) { document, instance ->
        document.unlinkingAssembly(instance.id) ?: document
    }
    val unlinked = kept.parts.filter { it.id !in goneParts && kept.sourceOf(it.id) in goneParts }.fold(kept) { document, instance ->
        document.unlinkingPart(instance.id) ?: document
    }
    return goneParts.fold(unlinked.copy(assemblies = unlinked.assemblies.filterNot { it.id in gone })) { document, part ->
        document.removingPart(part)
    }.withoutGonePatterns().followingInstances()
}

/** The document with [part] moved into [into], or to the document's own level; unchanged where that cannot hold it. */
fun Document.movingPart(part: PartId, into: AssemblyId?): Document {
    if (into != null && assemblies.none { it.id == into }) return this
    if (linkedAssemblyHolding(part) != null || into?.let(::linkedAssemblyAt) != null) return this
    return updatingPart(part) { it.copy(assembly = into) }.followingInstances()
}

/** The document with [assembly] moved into [into], or to the document's own level; unchanged where that cannot hold it. */
fun Document.movingAssembly(assembly: AssemblyId, into: AssemblyId?): Document {
    if (into != null && (into in assembliesWithin(assembly) || assemblies.none { it.id == into })) return this
    val held = assembly(assembly)
    if (held.parent?.let(::linkedAssemblyAt) != null || into?.let(::linkedAssemblyAt) != null) return this
    return copy(assemblies = assemblies.map { if (it.id == assembly) it.copy(parent = into) else it }).followingInstances()
}

/** The linked assembly [assembly] is, or is in; null where neither. */
private fun Document.linkedAssemblyAt(assembly: AssemblyId): AssemblyId? =
    generateSequence(assembly) { at -> assemblies.firstOrNull { it.id == at }?.parent }.take(assemblies.size + 1)
        .firstOrNull { at -> assemblies.firstOrNull { it.id == at }?.link != null }
