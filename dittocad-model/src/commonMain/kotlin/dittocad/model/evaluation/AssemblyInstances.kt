package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.AssemblyLink
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartLink
import dittocad.model.document.placedSince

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

/**
 * [followingInstances], given [followed], a document that already follows its instances: where this one differs from it
 * only in what its parts hold (their elements, features and parameters), every instance already holds what its source
 * does, so it is itself, and no part or place is looked up for any instance (the RC buggy's every edit step of a chamfer).
 */
fun Document.followingInstances(followed: Document?): Document =
    if (followed != null && sameInstancing(followed)) this else followingInstances()

/** Whether this and [other] hold the same assemblies and places, and the same parts in them, linked alike. */
private fun Document.sameInstancing(other: Document): Boolean =
    assemblies == other.assemblies && instancedPlacesAsIn(other) && parts.size == other.parts.size &&
        // The same parts, as a drag's steps leave them: none of them read again.
        (
            parts === other.parts || parts.indices.all { at ->
                // Read one by one: a pair of them was made for each part.
                val one = parts[at]
                val two = other.parts[at]
                one === two || (one.id == two.id && one.assembly == two.assembly && one.link == two.link && one.name == two.name)
            }
            )

/**
 * Whether the places an instance follows are as in [other]: where only some parts were placed elsewhere since, as at a
 * drag's step, those alone are looked at, and none of them stands in an instance or its source; the rest compared.
 */
private fun Document.instancedPlacesAsIn(other: Document): Boolean {
    val moved = placedSince(other) ?: return places == other.places
    // Each moved part's assemblies, out from the one it is in: the instances and sources found only where it is in one.
    val instancing by lazy { assemblies.mapNotNull { it.link?.source }.toSet() }
    return moved.none { part ->
        part in partsById && assembliesHolding(part).any { at -> assembliesById[at]?.link != null || at in instancing }
    }
}

/** One pass of [followingInstances]: each linked assembly's own level made to match its source's; itself where all do. */
internal fun Document.followedOnce(): Document = assemblies.filter { it.link != null }.also { InstancesFollowed.count() }
    .fold(this) { document, instance ->
        document.assembliesById[instance.id]?.let { document.following(it) } ?: document
    }

/** How many passes over the instances have been made to have them follow their sources: work, counted and never timed. */
object InstancesFollowed {
    var passes = 0L
        private set

    internal fun count() {
        passes++
    }
}

/** The document with linked assembly [instance]'s own level holding an instance of each part and assembly its source's does. */
private fun Document.following(instance: Assembly): Document {
    val link = checkNotNull(instance.link)
    // A source gone or holding the instance itself, as a link to an assembly around it would: it holds nothing.
    val source = assembliesById[link.source]?.takeUnless { instance.id in assembliesWithin(it.id) }
    val moved = linkPlacement(link)
    val wantedParts = parts.filter { source != null && it.assembly == source.id }
    val wantedAssemblies = assemblies.filter { source != null && it.parent == source.id }
    val heldParts = parts.filter { it.assembly == instance.id }
    val heldAssemblies = assemblies.filter { it.parent == instance.id }
    val wantedPartIds = wantedParts.mapTo(LinkedHashSet()) { it.id }
    val wantedAssemblyIds = wantedAssemblies.mapTo(LinkedHashSet()) { it.id }
    val goneParts = heldParts.filter { held -> held.link?.source !in wantedPartIds }.map { it.id }.toSet()
    val goneAssemblies = heldAssemblies.filter { held -> held.link?.source !in wantedAssemblyIds }
        .flatMap { assembliesWithin(it.id) }.toSet()
    // Nothing gone, nothing taken out: the document itself, not a copy of it, so an instance that already holds what its
    // source does leaves the document as it was, and every edit's pass over the instances makes nothing anew (the RC
    // buggy's every part looked up again for each instance at each step of a chamfer edited, 2026-11-20).
    val trimmed = if (goneAssemblies.isEmpty() && goneParts.isEmpty()) {
        this
    } else {
        goneAssemblies.fold(copy(assemblies = assemblies.filterNot { it.id in goneAssemblies })) { document, gone ->
            document.copy(parts = document.parts.filterNot { it.assembly == gone })
        }.let { document -> goneParts.fold(document) { next, part -> next.removingPart(part) } }
            .let { document -> document.copy(places = document.places.filter { place -> place.part in document.partsById }) }
    }
    val withParts = wantedParts.fold(trimmed) { document, wanted ->
        document.holdingInstanceOf(instance.id, wanted, moved after Joining.placementOf(this, wanted.id), moved.reflects)
    }
    return wantedAssemblies.fold(withParts) { document, wanted ->
        val nested = linkOf(wanted.id, moved)
        val held = document.assemblies.firstOrNull { it.parent == instance.id && it.link?.source == wanted.id }
        if (held?.link == nested) {
            document
        } else if (held != null) {
            document.copy(assemblies = document.assemblies.map { if (it.id == held.id) it.copy(link = nested) else it })
        } else {
            val (added, id) = document.addingAssembly(wanted.name, instance.id)
            added.copy(assemblies = added.assemblies.map { if (it.id == id) it.copy(link = nested) else it })
        }
    }
}

/**
 * The document with assembly [instance] holding an instance of [wanted] standing at [standing], made where it holds
 * none; in a mirror of its assembly ([reflects]), the mirror image of [wanted], placed so it stands reflected.
 */
private fun Document.holdingInstanceOf(instance: AssemblyId, wanted: Part, standing: Transform, reflects: Boolean): Document {
    val held = parts.firstOrNull { it.assembly == instance && it.link?.source == wanted.id }
    val linked = PartLink(wanted.id, mirrored = reflects)
    val (next, id) = held?.let { (if (it.link == linked) this else updatingPart(it.id) { part -> part.copy(link = linked) }) to it.id }
        ?: addingPart(wanted.name, instance).let { (added, id) -> added.updatingPart(id) { it.copy(link = linked) } to id }
    val at = Joining.placeOf(id, if (reflects) standing after MIRROR_IMAGE else standing)
    return if (next.places.firstOrNull { it.part == id } == at) next else next.copy(places = next.places.filterNot { it.part == id } + at)
}

/** Why assembly [assembly] cannot be unlinked; null where it can. */
fun Document.whyNotUnlinkableAssembly(assembly: AssemblyId): String? {
    val held = assembliesById[assembly] ?: return "it is not there"
    held.link ?: return "it is not an instance"
    val inInstance = generateSequence(held.parent) { at -> assembliesById[at]?.parent }
        .firstOrNull { assembly(it).link != null }
    return patternHoldingAssembly(assembly)?.let { "it is a copy of the pattern ${it.name}: dissolve the pattern first" }
        ?: inInstance?.let { "it is in ${assembly(it).name}, an instance: unlink ${assembly(it).name} instead" }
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
        val stoodFor = document.partsById[held.link?.source]
        val image = held.link?.mirrored == true
        val further = stoodFor?.link
        when {
            further != null -> document.updatingPart(held.id) { it.copy(link = further.copy(mirrored = further.mirrored != image)) }
            stoodFor != null -> document.updatingPart(held.id) { it.copy(link = PartLink(stoodFor.id, image)) }.unlinkingPart(held.id)
                ?: document
            else -> document
        }
    }
    return withParts.assemblies.filter { it.parent == assembly }.fold(withParts) { document, held ->
        val stoodFor = document.assembliesById[held.link?.source]
        val further = stoodFor?.link
        if (further != null) {
            val nested = linkOf(further.source, moved after linkPlacement(further))
            document.copy(assemblies = document.assemblies.map { if (it.id == held.id) it.copy(link = nested) else it })
        } else {
            document.unlinkedWithin(held.id)
        }
    }
}

/** The move a link writes: its placement, after the reflection in the YZ plane where it is mirrored. */
fun linkPlacement(link: AssemblyLink): Transform =
    Joining.transformOf(link.origin, link.x, link.y).let { if (link.mirrored) it after MIRROR_IMAGE else it }

/** A link to [source], moved by [placement]: one that reflects written as a mirrored link and a placement that does not. */
internal fun linkOf(source: AssemblyId, placement: Transform): AssemblyLink {
    val rigid = if (placement.reflects) placement after MIRROR_IMAGE else placement
    val (origin, x, y) = listOf(rigid.translation, rigid.direction(Vec3.X), rigid.direction(Vec3.Y))
    return AssemblyLink(source, listOf(origin.x, origin.y, origin.z), listOf(x.x, x.y, x.z), listOf(y.x, y.y, y.z), placement.reflects)
}
