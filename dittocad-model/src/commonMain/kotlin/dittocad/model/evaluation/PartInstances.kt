package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.document.PartLink

/** The part [part] is made as: its source where it is a linked instance, through instances of instances; else itself. */
fun Document.sourceOf(part: PartId): PartId {
    val byId = parts.associateBy { it.id }
    return generateSequence(part) { at -> byId[at]?.link?.source?.takeIf { it in byId && it != at } }.take(parts.size + 1).last()
}

/** The linked instances of [part], however deep in assemblies. */
fun Document.instancesOf(part: PartId): List<PartId> = parts.filter { it.link?.source == part }.map { it.id }

/**
 * The linked instance of an assembly [part] stands in, where it stands for a part of that assembly's source; null where it
 * is not in such an instance, and stands in the document by its own place.
 */
fun Document.linkedAssemblyHolding(part: PartId): AssemblyId? = assembliesHolding(part).lastOrNull { held -> assembly(held).link != null }

/**
 * The document with a linked instance of [part], named [name], beside it in its assembly, standing [offset] from where
 * it stands.
 */
fun Document.instancingPart(part: PartId, name: String, offset: Transform): Pair<Document, PartId> {
    val original = part(part)
    val (added, id) = addingPart(name, original.assembly)
    val linked = added.updatingPart(id) { it.copy(link = PartLink(sourceOf(part))) }
    val at = offset after Joining.placementOf(this, part)
    return linked.copy(places = linked.places + Joining.placeOf(id, at)) to id
}

/** Why part [part] cannot be unlinked; null where it can. */
fun Document.whyNotUnlinkable(part: PartId): String? {
    val link = parts.firstOrNull { it.id == part }?.link ?: return "it is not an instance"
    if (parts.none { it.id == link.source }) return "the part it is an instance of is not there"
    return linkedAssemblyHolding(part)?.let { "it is in ${assembly(it).name}, an instance: unlink ${assembly(it).name} instead" }
}

/**
 * The document with instance [part] unlinked: it keeps its id, name, place and
 * joints, and holds a copy of what its source is made of, its parameters, features and elements. It no longer follows the
 * source. Null where [whyNotUnlinkable] says why not.
 */
fun Document.unlinkingPart(part: PartId): Document? {
    if (whyNotUnlinkable(part) != null) return null
    val source = part(sourceOf(part))
    return updatingPart(part) {
        it.copy(
            parameters = source.parameters,
            features = source.features,
            nextFeature = source.nextFeature,
            elements = source.elements,
            nextElement = source.nextElement,
            link = null,
        )
    }
}

/** The document without part [part], each instance of it unlinked first so it keeps what it showed. */
fun Document.removingPartKeepingInstances(part: PartId): Document =
    parts.filter { it.link?.source == part }.fold(this) { document, instance -> document.unlinkingPart(instance.id) ?: document }
        .removingPart(part).followingInstances()
