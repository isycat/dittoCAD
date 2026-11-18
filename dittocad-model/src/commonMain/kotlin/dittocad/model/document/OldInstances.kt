package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The instances a file of version 73 to 81 kept as features of their own, taken out of its [json], each part's by its
 * place among the parts, for [linked] to make elements linked to their sources of.
 */
internal class OldInstances private constructor(val json: JsonObject, private val byPart: List<List<Taken>>) {
    /** One instance: its id, name, the element it placed again, where from it, and how turned. */
    private class Taken(val id: String, val name: String, val source: ElementId, val offset: List<String>, val angles: List<String>)

    /** [part], the [index]th, with each of its instances an element beside its source, linked to it, standing where it stood. */
    fun linked(index: Int, part: Part): Part = byPart.getOrNull(index).orEmpty().fold(part) { into, taken ->
        val source = into.elementsById[taken.source] ?: return@fold into
        val (added, id) = into.addingElement(taken.name, source.parent, source.joined)
        val origin = source.location.zip(taken.offset) { a, b ->
            if (b.trim() in NOTHING) {
                a
            } else if (a.trim() in NOTHING) {
                b
            } else {
                "$a + ($b)"
            }
        }
        val placed = added.copy(
            elements = added.elements.map {
                if (it.id ==
                    id
                ) {
                    it.copy(location = origin, rotation = taken.angles, link = ElementLink(taken.source))
                } else {
                    it
                }
            },
        )
        // What named the instance's faces and volumes names the element's now.
        val rename = { text: String -> text.replace(Regex("${Regex.escape(taken.id)}(?=[./])"), id.value) }
        placed.copy(features = placed.features.map { it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename)) })
    }

    companion object {
        /** [json] with its instances taken out; null where it has none. */
        fun taken(json: JsonObject): OldInstances? {
            val parts = (json[PARTS] as? JsonArray)?.map { it.jsonObject } ?: listOf(json)
            val byPart = parts.map { part -> (part[FEATURES] as? JsonArray).orEmpty().map { it.jsonObject }.filter(::isInstance) }
            if (byPart.all { it.isEmpty() }) return null
            val kept = parts.map { part ->
                val features = (part[FEATURES] as? JsonArray) ?: return@map part
                JsonObject(part + (FEATURES to JsonArray(features.filterNot { isInstance(it.jsonObject) })))
            }
            val stripped = if (PARTS in json) JsonObject(json + (PARTS to JsonArray(kept))) else kept.single()
            return OldInstances(stripped, byPart.map { it.map(::takenOf) })
        }

        private fun isInstance(feature: JsonObject): Boolean =
            (feature[DEFINITION] as? JsonObject)?.get(KIND)?.jsonPrimitive?.content == INSTANCE

        private fun takenOf(feature: JsonObject): Taken {
            val definition = checkNotNull(feature[DEFINITION]).jsonObject
            fun texts(key: String, absent: List<String>) = definition[key]?.jsonArray?.map { it.jsonPrimitive.content } ?: absent
            return Taken(
                feature.text(ID),
                feature.text(NAME),
                ElementId(definition.text(ELEMENT)),
                texts(ORIGIN, AT_ORIGIN),
                texts(ANGLES, UNTURNED),
            )
        }

        private fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.content.orEmpty()

        private val NOTHING = setOf("0 mm", "0", "0mm")
        private const val PARTS = "parts"
        private const val FEATURES = "features"
        private const val DEFINITION = "definition"
        private const val KIND = "kind"
        private const val INSTANCE = "instance"
        private const val ID = "id"
        private const val NAME = "name"
        private const val ELEMENT = "element"
        private const val ORIGIN = "origin"
        private const val ANGLES = "angles"
    }
}
