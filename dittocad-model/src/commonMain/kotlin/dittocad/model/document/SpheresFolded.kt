package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A file from before a sphere was a solid, read as one after: each sphere element, its own kind then, is a solid whose
 * shape is a sphere of its radius, about the same origin, made or applied as it was.
 */
internal object SpheresFolded {
    fun of(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> {
            val definition = element[DEFINITION] as? JsonObject
            if (definition != null && definition[KIND] == JsonPrimitive(SPHERE)) {
                JsonObject(element.mapValues { (key, value) -> if (key == DEFINITION) solidOf(definition) else of(value) })
            } else {
                JsonObject(element.mapValues { (_, value) -> of(value) })
            }
        }
        is JsonArray -> JsonArray(element.map(::of))
        else -> element
    }

    private fun solidOf(sphere: JsonObject): JsonObject {
        val shape = JsonObject(listOfNotNull(KIND to JsonPrimitive(SPHERE), sphere[RADIUS]?.let { RADIUS to it }).toMap())
        return JsonObject(sphere - KIND - RADIUS + mapOf(KIND to JsonPrimitive(SOLID), SHAPE to shape))
    }

    private const val DEFINITION = "definition"
    private const val KIND = "kind"
    private const val SPHERE = "sphere"
    private const val SOLID = "imported"
    private const val RADIUS = "radius"
    private const val SHAPE = "shape"
}
