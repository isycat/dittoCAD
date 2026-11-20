package dittocad.model.document

import dittocad.model.evaluation.buildsOn
import kotlinx.serialization.json.Json

/** What carrying elements and volumes from one part to another gives: the document as it then is, or why it cannot be. */
sealed interface Carrying {
    /** The document with them moved, and the id each was given in the part it went to, by its id in the part it left. */
    data class To(val document: Document, val ids: Map<String, String>) : Carrying

    /** They cannot go: [why] says what keeps them. */
    data class Held(val why: String) : Carrying
}

/**
 * This document with [pieces], elements and volumes of part [from], taken out of it and put in part [to] (owner report
 * 650): each given an id of its own there, as a paste gives one, what they name of each other naming them still, and
 * the parameters of [from] they read going with them where [to] has none of that name. [pieces] are as they will stand
 * in [to], at its own level where they are outermost; [gone] is every id of [from] they stand for.
 *
 * Moving keeps every link or nothing moves: where anything left in [from] builds on what goes, where what goes builds on
 * anything left, where a joint or a snap holds what goes, or where either part cannot change, it is [Carrying.Held], saying
 * why in plain words.
 */
fun Document.movingAcross(from: PartId, gone: Set<String>, pieces: Part, to: PartId): Carrying {
    val source = partsById[from]
    val target = partsById[to]
    val parameters = if (source != null && target != null) carriedParameters(source, target, pieces) else null
    val why = when {
        source == null || target == null -> "that part is gone"
        else -> refusedPart(source, target) ?: refusedLinks(source, gone, pieces) ?: refusedHolds(from, source, gone)
            ?: "${target.name} has a parameter of the same name with another value".takeIf { parameters == null }
    }
    if (why != null || source == null || parameters == null) return Carrying.Held(why ?: "that part is gone")
    val (renamed, ids) = partsById.getValue(to).renumbered(pieces)
    val left = source.copy(
        elements = source.elements.filterNot { it.id.value in gone },
        features = source.features.filterNot { it.id.value in gone },
    )
    val moved = updatingPart(from) { left }.updatingPart(to) { it.adding(renamed).copy(parameters = it.parameters + parameters) }
    return Carrying.To(moved, ids)
}

// Why [source] cannot give, or [target] take, anything; null where both can.
private fun refusedPart(source: Part, target: Part): String? = when {
    source.id == target.id -> "it is in that part already"
    source.locked -> "${source.name} is locked"
    target.locked -> "${target.name} is locked"
    target.link != null -> "${target.name} is an instance, made as its source is"
    target.from != null -> "${target.name} is imported, and changes only in its own document"
    source.link != null || source.from != null -> "${source.name} is made elsewhere, and changes only there"
    else -> null
}

// Why the dependency graph keeps [pieces] in [source]: something left builds on them, or they on something left.
private fun refusedLinks(source: Part, gone: Set<String>, pieces: Part): String? = sequenceOf(
    {
        source.features.filterNot { it.id.value in gone }.firstNotNullOfOrNull { feature ->
            feature.buildsOn().firstOrNull { it.value in gone }
                ?.let { "${feature.name} builds on ${source.feature(it).name}, which would leave it" }
        }
    },
    {
        pieces.features.firstNotNullOfOrNull { feature ->
            feature.buildsOn().firstOrNull { it.value !in gone && source.featureOrNull(it) != null }
                ?.let { "${feature.name} builds on ${source.feature(it).name}, which stays in ${source.name}" }
        }
    },
    // An instance stands for its source: the two go together or not at all.
    {
        source.elements.firstNotNullOfOrNull { element ->
            val from = element.link?.source ?: return@firstNotNullOfOrNull null
            when {
                element.id.value in gone && from.value !in gone ->
                    "${element.name} is an instance of ${source.elementsById[from]?.name ?: "an element"}, which stays"
                element.id.value !in gone && from.value in gone -> "${element.name} is an instance of what would leave"
                else -> null
            }
        }
    },
).firstNotNullOfOrNull { it() }

// Why a joint or a snap of the document keeps what goes from leaving part [from]; null where none holds it.
private fun Document.refusedHolds(from: PartId, source: Part, gone: Set<String>): String? {
    val held = { text: String -> ID_IN.findAll(text).any { it.groupValues[1] in gone } }
    joints.firstOrNull { joint ->
        listOf(joint.a, joint.b).any { it.part == from && held(json.encodeToString(PartFace.serializer(), it)) }
    }?.let { return "the joint ${it.name} holds it to ${source.name}" }
    snapLinks.firstOrNull { link ->
        (link.handle.part == from && held(json.encodeToString(SnappedHandle.serializer(), link.handle))) ||
            (link.to.part == from && held(json.encodeToString(Anchor.serializer(), link.to)))
    }?.let { return "a snap holds it where it is in ${source.name}" }
    return null
}

/**
 * The parameters of [source] that [pieces] read, themselves or through other parameters, which [target] lacks; null
 * where [target] has one of the same name written otherwise, which the pieces would then read instead.
 */
private fun carriedParameters(source: Part, target: Part, pieces: Part): List<Parameter>? {
    val own = source.parameters.associateBy { it.name }
    val read = pieces.features.flatMap { it.definition.namesRead(null) + it.namesStanding } +
        pieces.elements.flatMap { (it.location + it.rotation + it.origin).flatMap(::namesIn) }
    val needed = generateSequence(read.filter(own::containsKey).toSet()) { names ->
        (names + names.flatMap { namesIn(own.getValue(it).expression) }.filter(own::containsKey)).takeIf { it != names }
    }.last()
    val theirs = target.parameters.associateBy { it.name }
    if (needed.any { name -> theirs[name]?.let { it.expression != own.getValue(name).expression } == true }) return null
    return source.parameters.filter { it.name in needed && it.name !in theirs }
}

private val json = Json { encodeDefaults = false }

// An element's or a feature's id within serialized text, whole.
private val ID_IN = Regex("""(?<![A-Za-z0-9_])([EF]\d+)(?![0-9])""")
