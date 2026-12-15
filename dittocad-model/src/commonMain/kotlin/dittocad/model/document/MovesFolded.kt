package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * A file from before volumes had placements, read as one with them: each move element it holds is folded into the
 * placement of the features that made the volumes it moved, and is gone, with the links its handle was snapped by. A
 * move of volumes placed already carries them on from there; one that rotates or scales them as well about where its
 * handle stood takes that place as theirs, the carry before it kept.
 */
internal object MovesFolded {
    fun of(tree: JsonObject): JsonObject {
        val folded = LinkedHashSet<String>()
        val parts = (tree[PARTS] as? JsonArray)?.let { parts ->
            JsonArray(parts.map { part -> (part as? JsonObject)?.let { folding(it, folded) } ?: part })
        }
        val read = if (parts != null) JsonObject(tree + (PARTS to parts)) else folding(tree, folded)
        val links = (read[SNAP_LINKS] as? JsonArray)?.filterNot { link -> ownerOf(link) in folded } ?: return read
        return JsonObject(read + (SNAP_LINKS to JsonArray(links)))
    }

    /** [scope], a part or a file of one, its moves folded into its makers' placements; their ids go into [folded]. */
    private fun folding(scope: JsonObject, folded: MutableSet<String>): JsonObject {
        val features = (scope[FEATURES] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return scope
        val moves = features.filter { (it[DEFINITION] as? JsonObject)?.get(KIND) == JsonPrimitive(MOVE) }
        if (moves.isEmpty()) return scope
        val placements = LinkedHashMap<String, JsonObject>()
        features.forEach { feature -> (feature[PLACEMENT] as? JsonObject)?.let { placements[idOf(feature)] = it } }
        moves.forEach { move ->
            folded += idOf(move)
            val definition = move.getValue(DEFINITION) as JsonObject
            val placement = JsonObject(definition - KIND - BODIES)
            val makers = (definition[BODIES] as? JsonArray).orEmpty().map { it.jsonPrimitive.content.substringBefore('/') }.distinct()
            makers.forEach { maker -> placements[maker] = placements[maker]?.let { after(it, placement) } ?: placement }
        }
        val kept = features.filter { idOf(it) !in folded }.map { feature ->
            placements[idOf(feature)]?.let { JsonObject(feature + (PLACEMENT to it)) } ?: feature
        }
        return JsonObject(scope + (FEATURES to JsonArray(kept)))
    }

    /** The placement of volumes placed by [first], then moved by [then]. */
    private fun after(first: JsonObject, then: JsonObject): JsonObject {
        val carried = lengths(first[BY])
        val carry = lengths(then[BY]).zip(carried) { by, before -> sum(before, by) }
        if (turnsOrGrows(then)) {
            // It turned or grew them about where its handle stood, as the first placement had carried them there.
            val pivot = lengths(then[PIVOT]).zip(carried) { at, before -> difference(at, before) }
            val about = (then[ABOUT] as? JsonObject)?.let { about ->
                val origin = about[ORIGIN]?.let { lengths(it).zip(carried) { at, before -> difference(at, before) } }
                origin?.let { JsonObject(about + (ORIGIN to texts(it))) } ?: about
            }
            return JsonObject(then + listOfNotNull(BY to texts(carry), PIVOT to texts(pivot), about?.let { ABOUT to it }))
        }
        return JsonObject(first + (BY to texts(carry)))
    }

    private fun turnsOrGrows(placement: JsonObject): Boolean =
        placement[ANGLE]?.jsonPrimitive?.content.let { it != null && it != NO_TURN } ||
            placement[SCALE]?.jsonPrimitive?.content.let { it != null && it != UNSCALED }

    private fun lengths(element: JsonElement?): List<String> = (element as? JsonArray)?.map { it.jsonPrimitive.content } ?: AT_ORIGIN

    private fun texts(lengths: List<String>) = JsonArray(lengths.map(::JsonPrimitive))

    private fun sum(a: String, b: String) = if (isNothing(a)) {
        b
    } else if (isNothing(b)) {
        a
    } else {
        "($a) + ($b)"
    }

    private fun difference(a: String, b: String) = if (isNothing(b)) a else "($a) - ($b)"

    private fun isNothing(length: String) = length.trim() == NOTHING

    private fun idOf(feature: JsonObject): String = feature[ID]?.jsonPrimitive?.content.orEmpty()

    private fun ownerOf(link: JsonElement): String? =
        (((link as? JsonObject)?.get(HANDLE) as? JsonObject)?.get(OF) as? JsonObject)?.get(FEATURE)?.jsonPrimitive?.content

    private const val PARTS = "parts"
    private const val FEATURES = "features"
    private const val DEFINITION = "definition"
    private const val PLACEMENT = "placement"
    private const val KIND = "kind"
    private const val MOVE = "move"
    private const val BODIES = "bodies"
    private const val BY = "by"
    private const val PIVOT = "pivot"
    private const val ABOUT = "about"
    private const val ORIGIN = "origin"
    private const val ANGLE = "angle"
    private const val SCALE = "scale"
    private const val ID = "id"
    private const val SNAP_LINKS = "snapLinks"
    private const val HANDLE = "handle"
    private const val OF = "of"
    private const val FEATURE = "feature"
    private const val NOTHING = "0 mm"
}
