package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Unit
import dittocad.model.document.SavedPick
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The JSON schema of a tool's input, made from its declared [ToolInput]s alone: picks from the very form a selection
 * group keeps them in ([SavedPick]), sizes as their fields take them, with their units and the value each starts at.
 */
object ToolSchemas {
    /** How each pick names its kind. */
    private const val KIND = "type"

    /** Picks as a client writes them and a tool reads them. */
    val picksFormat = Json { classDiscriminator = KIND }

    private val picksSerializer = ListSerializer(SavedPick.serializer())

    /** [picks] read as a client wrote them. */
    fun picksOf(picks: JsonElement): List<SavedPick> = picksFormat.decodeFromJsonElement(picksSerializer, picks)

    /** [pick] written as a client writes it. */
    fun written(pick: SavedPick): String = picksFormat.encodeToString(SavedPick.serializer(), pick)

    /** The input schema of a tool taking [inputs]. */
    fun of(inputs: List<ToolInput>): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { inputs.forEach { put(it.name, of(it)) } }
        put("required", JsonArray(inputs.filter(::required).map { JsonPrimitive(it.name) }))
        put("additionalProperties", false)
    }

    /** Whether a client must give [input]: picks a tool waits for, and text. A size left out starts where the tool starts it. */
    fun required(input: ToolInput): Boolean = when (input) {
        is ToolInput.Picks -> input.waits
        is ToolInput.Size, is ToolInput.Choice, is ToolInput.Point -> false
        is ToolInput.Text -> true
    }

    private fun of(input: ToolInput): JsonObject = when (input) {
        is ToolInput.Picks -> buildJsonObject {
            put("type", "array")
            put("description", "${input.about}. " + if (input.waits) PICKS_WAITED else PICKS_OR_SELECTED)
            putJsonObject("items") { put("oneOf", JsonArray(PickKind.entries.filter { it in input.kinds }.map(::pickSchema))) }
            if (input.waits) put("minItems", 1)
        }
        is ToolInput.Size -> buildJsonObject {
            put("type", "string")
            put("description", "${input.about}: ${written(input.dimension)}. Starts at ${input.start}.")
            put("default", input.start)
        }
        is ToolInput.Choice -> buildJsonObject {
            put("type", "string")
            put("description", "${input.about}. Starts as ${input.chosen}.")
            put("enum", JsonArray(input.options.map(::JsonPrimitive)))
            put("default", input.chosen)
        }
        is ToolInput.Point -> buildJsonObject {
            put("type", "array")
            put("description", "${input.about}: x, y and z, each ${written(Dimension.LENGTH)}.")
            putJsonObject("items") { put("type", "string") }
            put("minItems", input.coordinates.size)
            put("maxItems", input.coordinates.size)
            put("default", JsonArray(input.coordinates.map(::JsonPrimitive)))
        }
        is ToolInput.Text -> buildJsonObject {
            put("type", "string")
            put("description", input.about)
        }
    }

    /** What a number of [dimension] is written as, with the units it takes. */
    private fun written(dimension: Dimension): String = Unit.entries.filter { it.dimension == dimension }.map { it.symbol }.let { units ->
        if (units.isEmpty()) {
            "a plain number, or an expression of the part's parameters"
        } else {
            "$dimension with its unit (${units.joinToString()}), or an expression of the part's parameters, as typed in its field"
        }
    }

    /** One pick of [kind], its fields as [SavedPick] keeps them. */
    private fun pickSchema(kind: PickKind): JsonObject {
        // A sealed class is described as its kind's name, then its subclasses, each by that name.
        val descriptor = SavedPick.serializer().descriptor.getElementDescriptor(1).elementDescriptors.first { it.serialName == kind.word }
        val schema = schemaOf(descriptor)
        return buildJsonObject {
            put("type", "object")
            put("title", kind.word)
            putJsonObject("properties") {
                putJsonObject(KIND) { put("const", kind.word) }
                schema["properties"]?.let { properties -> (properties as JsonObject).forEach { (name, value) -> put(name, value) } }
            }
            put(
                "required",
                buildJsonArray {
                    add(JsonPrimitive(KIND))
                    (schema["required"] as? JsonArray)?.forEach(::add)
                },
            )
            put("additionalProperties", false)
        }
    }

    /** The JSON schema of what [descriptor] serializes, as kotlinx.serialization writes it. */
    internal fun schemaOf(descriptor: SerialDescriptor): JsonObject = when {
        descriptor.isInline -> schemaOf(descriptor.getElementDescriptor(0))
        else -> when (descriptor.kind) {
            PrimitiveKind.STRING, PrimitiveKind.CHAR -> buildJsonObject { put("type", "string") }
            PrimitiveKind.BOOLEAN -> buildJsonObject { put("type", "boolean") }
            PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG -> buildJsonObject { put("type", "integer") }
            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> buildJsonObject { put("type", "number") }
            StructureKind.LIST -> buildJsonObject {
                put("type", "array")
                put("items", schemaOf(descriptor.getElementDescriptor(0)))
            }
            StructureKind.CLASS, StructureKind.OBJECT -> buildJsonObject {
                put("type", "object")
                val elements = List(descriptor.elementsCount) { it }
                putJsonObject("properties") {
                    elements.forEach { put(descriptor.getElementName(it), schemaOf(descriptor.getElementDescriptor(it))) }
                }
                putJsonArray("required") {
                    elements.filterNot(descriptor::isElementOptional).forEach { add(JsonPrimitive(descriptor.getElementName(it))) }
                }
            }
            else -> error("no JSON schema for ${descriptor.serialName}, a ${descriptor.kind}")
        }
    }

    private const val PICKS_WAITED = "Each as list_faces and list_edges give it, or a part, element, feature or volume by its id."
    private const val PICKS_OR_SELECTED =
        "Each as list_faces and list_edges give it, or a part, element, feature or volume by its id; left out, what is selected."
}
