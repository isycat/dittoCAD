package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ElementLink
import dittocad.model.document.Part
import dittocad.model.document.renumbered

/**
 * The part with a linked instance of element [element], named [name], beside it in what holds it, moved [offset] from
 * it; and the instance, an element as the source is, linked to it (owner, 2026-11-16). It stands for all the source
 * holds and follows every edit of it, and is unlinked into a copy of its own.
 */
fun Part.instancing(element: ElementId, name: String, offset: List<String>): Pair<Part, ElementId> {
    val source = element(element)
    val (added, id) = addingElement(name, source.parent, source.joined)
    return added.copy(
        elements = added.elements.map {
            if (it.id ==
                id
            ) {
                it.copy(
                    location = plus(source.location, offset),
                    rotation = source.rotation,
                    origin = source.origin,
                    link = ElementLink(element),
                )
            } else {
                it
            }
        },
    ) to id
}

/** The instances of [element], the elements linked to it. */
fun Part.instancesOf(element: ElementId): List<ElementId> = elements.filter { it.link?.source == element }.map { it.id }

/** The element [element] stands for: its source where it is an instance, through instances of instances; else itself. */
fun Part.sourceOf(element: ElementId): ElementId = generateSequence(element) { at ->
    elementsById[at]?.link?.source?.takeIf { it in elementsById && it != at }
}.take(elements.size + 1).last()

/** The element body [body] was made in: its maker's, or the instance that stands for it; null for the part. */
fun Part.elementMaking(body: BodyId): ElementId? =
    featureOrNull(body.creator)?.element ?: ElementId(body.creator.value).takeIf { elementsById[it]?.link != null }

/** Why instance [instance] cannot be unlinked; null where it can. */
fun Part.whyNotUnlinkable(instance: ElementId): String? {
    val link = elementsById[instance]?.link ?: return "it is not an instance"
    // Its copy is held where the instance stands, turned as it is, so it stands as the instance stood.
    return "the element it is an instance of is not there".takeIf { link.source !in elementsById }
}

/**
 * The part with instance [instance] unlinked (owner, 2026-11-16): it keeps its id,
 * name and place, and holds a copy of all its source holds, features and elements, each with an id of its own; what
 * named the instance's faces and volumes names the copies'. It no longer follows the source. Null where
 * [whyNotUnlinkable] says why not.
 */
fun Part.unlinkingInstance(instance: ElementId): Part? {
    if (whyNotUnlinkable(instance) != null) return null
    val source = element(checkNotNull(element(instance).link).source)
    val inside = within(source.id)
    val (copies, ids) = renumbered(
        Part(elements = elements.filter { it.id in inside }, features = features.filter { it.element in inside }),
    )
    val top = ElementId(ids.getValue(source.id.value))
    val held = copies.copy(
        elements = copies.elements.filter { it.id != top }.map { if (it.parent == top) it.copy(parent = instance) else it },
        features = copies.features.map { if (it.element == top) it.copy(element = instance) else it },
    )
    // What named the instance's faces and volumes names the copies' now.
    val renames = ids.filterKeys { it.startsWith(FEATURE) }.flatMap { (old, new) ->
        listOf("${instance.value}.$old" to new, "${instance.value}/$old" to new)
    }
    val rename = { text: String ->
        renames.fold(text) { written, (old, new) -> written.replace(Regex("${Regex.escape(old)}(?![0-9])"), new) }
    }
    val unlinked = copy(
        elements = elements.map { if (it.id == instance) it.copy(link = null, joined = source.joined) else it },
        features = features.map { it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename)) },
    )
    return unlinked.copy(
        elements = unlinked.elements + held.elements,
        features = unlinked.features + held.features,
        nextElement = unlinked.nextElement + copies.elements.size,
        nextFeature = unlinked.nextFeature + copies.features.size,
    )
}

private const val FEATURE = "F"
