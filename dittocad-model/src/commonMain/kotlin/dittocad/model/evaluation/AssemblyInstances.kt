package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.AssemblyLink
import dittocad.model.document.Document
import dittocad.model.document.PartLink

/**
 * The document with a linked instance of [assembly], named [name], beside it in what holds it, everything in it standing
 * [offset] from where the source's stands; and the instance's id.
 */
fun Document.instancingAssembly(assembly: AssemblyId, name: String, offset: Transform): Pair<Document, AssemblyId> {
    val original = assembly(assembly)
    // An instance of an instance stands for the first source, moved as both links move it.
    val (source, standing) = original.link?.let { it.source to (offset after linkPlacement(it)) } ?: (assembly to offset)
    val (added, id) = addingAssembly(name, original.parent)
    val linked = added.copy(assemblies = added.assemblies.map { if (it.id == id) it.copy(link = linkOf(source, standing)) else it })
    return linked.followingInstances() to id
}

/**
 * The document with every linked assembly holding what its source holds, as it is now: an instance of each of the source's
 * parts and assemblies, the parts standing where the source's stand moved by the link; none it no longer holds. Every edit
 * of a document goes through it, so an instance follows its source.
 */
fun Document.followingInstances(): Document = generateSequence(this) { it.followedOnce() }
    .zipWithNext().firstOrNull { (before, after) -> before == after }?.first
    ?: error("assembly instances do not settle")

/** One pass of [followingInstances]: each linked assembly's own level made to match its source's. */
private fun Document.followedOnce(): Document = assemblies.filter { it.link != null }.fold(this) { document, instance ->
    document.assemblies.firstOrNull { it.id == instance.id }?.let { document.following(it) } ?: document
}

/** The document with linked assembly [instance]'s own level holding an instance of each part and assembly its source's does. */
private fun Document.following(instance: Assembly): Document {
    val link = checkNotNull(instance.link)
    // A source gone or holding the instance itself, as a link to an assembly around it would: it holds nothing.
    val source = assemblies.firstOrNull { it.id == link.source }?.takeUnless { instance.id in assembliesWithin(it.id) }
    val moved = linkPlacement(link)
    val wantedParts = parts.filter { source != null && it.assembly == source.id }
    val wantedAssemblies = assemblies.filter { source != null && it.parent == source.id }
    val heldParts = parts.filter { it.assembly == instance.id }
    val heldAssemblies = assemblies.filter { it.parent == instance.id }
    val goneParts = heldParts.filter { held -> wantedParts.none { it.id == held.link?.source } }.map { it.id }.toSet()
    val goneAssemblies = heldAssemblies.filter { held -> wantedAssemblies.none { it.id == held.link?.source } }
        .flatMap { assembliesWithin(it.id) }.toSet()
    val trimmed = goneAssemblies.fold(copy(assemblies = assemblies.filterNot { it.id in goneAssemblies })) { document, gone ->
        document.copy(parts = document.parts.filterNot { it.assembly == gone })
    }.let { document -> goneParts.fold(document) { next, part -> next.removingPart(part) } }
        .let { document -> document.copy(places = document.places.filter { place -> document.parts.any { it.id == place.part } }) }
    val withParts = wantedParts.fold(trimmed) { document, wanted ->
        val held = document.parts.firstOrNull { it.assembly == instance.id && it.link?.source == wanted.id }
        val (next, id) = held?.let { document to it.id } ?: document.addingPart(wanted.name, instance.id).let { (added, id) ->
            added.updatingPart(id) { it.copy(link = PartLink(wanted.id)) } to id
        }
        val at = Joining.placeOf(id, moved after Joining.placementOf(this, wanted.id))
        if (next.places.firstOrNull { it.part == id } == at) next else next.copy(places = next.places.filterNot { it.part == id } + at)
    }
    return wantedAssemblies.fold(withParts) { document, wanted ->
        val nested = linkOf(wanted.id, moved)
        val held = document.assemblies.firstOrNull { it.parent == instance.id && it.link?.source == wanted.id }
        if (held != null) {
            document.copy(assemblies = document.assemblies.map { if (it.id == held.id) it.copy(link = nested) else it })
        } else {
            val (added, id) = document.addingAssembly(wanted.name, instance.id)
            added.copy(assemblies = added.assemblies.map { if (it.id == id) it.copy(link = nested) else it })
        }
    }
}

/** Why assembly [assembly] cannot be unlinked; null where it can. */
fun Document.whyNotUnlinkableAssembly(assembly: AssemblyId): String? {
    val held = assemblies.firstOrNull { it.id == assembly } ?: return "it is not there"
    held.link ?: return "it is not an instance"
    return generateSequence(held.parent) { at -> assemblies.firstOrNull { it.id == at }?.parent }
        .firstOrNull {
            assembly(it).link != null
        }?.let { "it is in ${assembly(it).name}, an instance: unlink ${assembly(it).name} instead" }
}

/**
 * The document with assembly instance [assembly] unlinked: an assembly of its own, holding what its source held as the
 * source holds it, each part an instance where the source's is one and a copy of its own where the source's is not, and
 * each assembly in it likewise. It no longer follows the source. Null where [whyNotUnlinkableAssembly] says why not.
 */
fun Document.unlinkingAssembly(assembly: AssemblyId): Document? {
    if (whyNotUnlinkableAssembly(assembly) != null) return null
    return unlinkedWithin(assembly)
}

private fun Document.unlinkedWithin(assembly: AssemblyId): Document {
    val link = assembly(assembly).link ?: return this
    val moved = linkPlacement(link)
    val loose = copy(assemblies = assemblies.map { if (it.id == assembly) it.copy(link = null) else it })
    val withParts = loose.parts.filter { it.assembly == assembly }.fold(loose) { document, held ->
        val stoodFor = document.parts.firstOrNull { it.id == held.link?.source }
        when {
            stoodFor?.link != null -> document.updatingPart(held.id) { it.copy(link = stoodFor.link) }
            stoodFor != null -> document.updatingPart(held.id) { it.copy(link = PartLink(stoodFor.id)) }.unlinkingPart(held.id) ?: document
            else -> document
        }
    }
    return withParts.assemblies.filter { it.parent == assembly }.fold(withParts) { document, held ->
        val stoodFor = document.assemblies.firstOrNull { it.id == held.link?.source }
        val further = stoodFor?.link
        if (further != null) {
            val nested = linkOf(further.source, moved after linkPlacement(further))
            document.copy(assemblies = document.assemblies.map { if (it.id == held.id) it.copy(link = nested) else it })
        } else {
            document.unlinkedWithin(held.id)
        }
    }
}

/** The placement a link writes. */
fun linkPlacement(link: AssemblyLink): Transform = Joining.transformOf(link.origin, link.x, link.y)

/** A link to [source], moved by [placement]. */
private fun linkOf(source: AssemblyId, placement: Transform): AssemblyLink {
    val (origin, x, y) = listOf(placement.translation, placement.direction(Vec3.X), placement.direction(Vec3.Y))
    return AssemblyLink(source, listOf(origin.x, origin.y, origin.z), listOf(x.x, x.y, x.z), listOf(y.x, y.y, y.z))
}
