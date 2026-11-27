package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.partFound
import dittocad.model.document.placing

/** The part [part] is made as: its source where it is a linked instance, through instances of instances; else itself. */
fun Document.sourceOf(part: PartId): PartId = if (partFound(part)?.link == null) part else linkChain(part).last()

/** [part] and each part it is linked to in turn, to its source; never longer than the parts there are. */
private fun Document.linkChain(part: PartId): Sequence<PartId> =
    generateSequence(part) { at -> partsById[at]?.link?.source?.takeIf { it in partsById && it != at } }.take(parts.size + 1)

/**
 * Whether [part] is made reflected: its [source][sourceOf] made as its features make it, then reflected, where an odd
 * number of the links from it to the source are mirrored, the source itself made reflected counting as one more.
 */
fun Document.isMirrorImage(part: PartId): Boolean {
    // A part linked to none is its own source: no chain of links followed, twice, for each part of a large file.
    val found = partsById[part]
    if (found != null && found.link == null) return found.reflected
    return linksMirror(part) != (partsById[sourceOf(part)]?.reflected == true)
}

/** Whether an odd number of the links from [part] to its source are mirrored. */
private fun Document.linksMirror(part: PartId): Boolean = linkChain(part).count { partsById[it]?.link?.mirrored == true } % 2 == 1

/** A link to what [part] is made from, mirrored as it is: what a linked instance of [part] holds. */
fun Document.linkLike(part: PartId): PartLink = PartLink(sourceOf(part), mirrored = linksMirror(part))

/** The reflection a mirror image is made with: in the plane of the part's own Y and Z axes. */
val MIRROR_IMAGE: Transform = Transform.reflection(Vec3.ZERO, Vec3.X)

/** The linked instances of [part], however deep in assemblies. */
fun Document.instancesOf(part: PartId): List<PartId> = parts.filter { it.link?.source == part }.map { it.id }

/**
 * The linked instance of an assembly [part] stands in, where it stands for a part of that assembly's source; null where it
 * is not in such an instance, and stands in the document by its own place.
 */
fun Document.linkedAssemblyHolding(part: PartId): AssemblyId? = assembliesHolding(part).lastOrNull { held -> assembly(held).link != null }

/**
 * The document with a linked instance of [part], named [name], beside it in its assembly, standing [offset] from where
 * it stands (owner, 2026-11-16).
 */
fun Document.instancingPart(part: PartId, name: String, offset: Transform): Pair<Document, PartId> {
    val original = part(part)
    val (added, id) = addingPart(name, original.assembly)
    val linked = added.updatingPart(id) { it.copy(link = linkLike(part)) }
    val at = offset after Joining.placementOf(this, part)
    return linked.placing(listOf(Joining.placeOf(id, at))) to id
}

/** Why part [part] cannot be unlinked; null where it can. */
fun Document.whyNotUnlinkable(part: PartId): String? {
    val link = partsById[part]?.link ?: return "it is not an instance"
    if (link.source !in partsById) return "the part it is an instance of is not there"
    return patternHolding(part)?.let { "it is a copy of the pattern ${it.name}: dissolve the pattern first" }
        ?: linkedAssemblyHolding(part)?.let { "it is in ${assembly(it).name}, an instance: unlink ${assembly(it).name} instead" }
}

/**
 * The document with instance [part] unlinked (owner): it keeps its id, name, place and
 * joints, and holds a copy of what its source is made of, its parameters, features and elements. It no longer follows the
 * source. Null where [whyNotUnlinkable] says why not.
 */
fun Document.unlinkingPart(part: PartId): Document? {
    if (whyNotUnlinkable(part) != null) return null
    val source = part(sourceOf(part))
    // A mirror image keeps standing as one: its features made, then reflected.
    val reflected = isMirrorImage(part)
    return updatingPart(part) {
        it.copy(
            parameters = source.parameters,
            features = source.features,
            nextFeature = source.nextFeature,
            elements = source.elements,
            nextElement = source.nextElement,
            link = null,
            reflected = reflected,
        )
    }
}

/** The document without part [part], each instance of it unlinked first so it keeps what it showed. */
fun Document.removingPartKeepingInstances(part: PartId): Document =
    // A pattern of it is dissolved first, so its copies are unlinked as any instance is.
    (if (patterns.none { part in it.sources }) this else copy(patterns = patterns.filterNot { part in it.sources })).let { freed ->
        freed.parts.filter { it.link?.source == part }.fold(freed) { document, instance -> document.unlinkingPart(instance.id) ?: document }
    }.removingPart(part).followingInstances()
