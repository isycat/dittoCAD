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
import kotlinx.serialization.json.jsonPrimitive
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

    /** The input schema of a tool taking [inputs], each said with when it applies; what is only read is no input. */
    fun of(inputs: List<Declared>): JsonObject {
        val given = inputs.filterNot { it.input is ToolInput.Reading }
        return buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { given.forEach { put(it.input.name, of(it)) } }
            put("required", JsonArray(given.map { it.input }.filter(::required).map { JsonPrimitive(it.name) }))
            put("additionalProperties", false)
        }
    }

    /**
     * Whether a client must give [input]: picks a tool waits for, and text. A value left out starts where the tool
     * starts it.
     */
    fun required(input: ToolInput): Boolean = when (input) {
        is ToolInput.Picks -> input.waits
        is ToolInput.Text -> true
        is ToolInput.Size, is ToolInput.Choice, is ToolInput.OnOff, is ToolInput.Code, is ToolInput.Point, is ToolInput.Operation,
        is ToolInput.Targets, is ToolInput.Reference, is ToolInput.Number, is ToolInput.Reading,
        -> false
    }

    /** The schema of one [declared] input, its description saying when it applies where it does not always. */
    private fun of(declared: Declared): JsonObject = of(declared.input).let { schema ->
        val applies = declared.applies ?: return@let schema
        JsonObject(
            schema + ("description" to JsonPrimitive("${schema.getValue("description").jsonPrimitive.content} Applies when $applies.")),
        )
    }

    private fun of(input: ToolInput): JsonObject = when (input) {
        is ToolInput.Picks -> buildJsonObject {
            put("type", "array")
            put("description", "${input.about}. " + if (input.waits) PICKS_WAITED else PICKS_OR_SELECTED)
            putJsonObject("items") { put("oneOf", JsonArray(PickKind.entries.filter { it in input.kinds }.map(::pickSchema))) }
            if (input.waits) put("minItems", 1)
        }
        is ToolInput.Size -> number("${input.about}: ${written(input.dimension)}.", input.start)
        is ToolInput.Number -> {
            val sign = if (input.positive) ", never negative" else ""
            number("${input.about}: ${written(input.dimension)}$sign.", input.written)
        }
        is ToolInput.Choice -> words("${input.about}.", input.options, input.chosen)
        is ToolInput.Code -> buildJsonObject {
            put("type", "string")
            put("description", "The script, in dittoCAD's code: what it makes, from its own values and the part's parameters.")
            put("default", input.source)
        }
        is ToolInput.OnOff -> buildJsonObject {
            put("type", "boolean")
            put("description", "${input.about}: ${input.tip} Starts ${if (input.on) "on" else "off"}.")
            put("default", input.on)
        }
        is ToolInput.Operation -> words(
            "What its volume does: a new volume, or added to, cut from or intersected with the volumes it acts on.",
            Makes.entries.map {
                it.label
            },
            input.chosen.label,
        )
        is ToolInput.Point -> buildJsonObject {
            put("type", "array")
            put("description", "${input.about}: x, y and z, each ${written(Dimension.LENGTH)}.")
            putJsonObject("items") { put("type", "string") }
            put("minItems", input.coordinates.size)
            put("maxItems", input.coordinates.size)
            put("default", JsonArray(input.coordinates.map(::JsonPrimitive)))
        }
        is ToolInput.Targets -> buildJsonObject {
            put("type", "array")
            put("description", ACTS_ON)
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject(VOLUME) { put("type", "string") }
                    putJsonObject(ACTS) { put("type", "boolean") }
                }
                put("required", JsonArray(listOf(JsonPrimitive(VOLUME), JsonPrimitive(ACTS))))
                put("additionalProperties", false)
            }
        }
        is ToolInput.Reference -> reference(input)
        is ToolInput.Text -> buildJsonObject {
            put("type", "string")
            put("description", input.about)
        }
        is ToolInput.Reading -> error("${input.text} is read, not given")
    }

    private fun number(description: String, start: String) = buildJsonObject {
        put("type", "string")
        put("description", "$description Starts at $start.")
        put("default", start)
    }

    private fun words(description: String, options: List<String>, chosen: String) = buildJsonObject {
        put("type", "string")
        put("description", "$description Starts as $chosen.")
        put("enum", JsonArray(options.map(::JsonPrimitive)))
        put("default", chosen)
    }

    /** One of the part's things, by id, or where it takes one, a face picked on the model, as list_faces gives it. */
    private fun reference(input: ToolInput.Reference): JsonObject {
        val named = input.options.joinToString { "$it (${input.named(it)})" }.ifEmpty { "none in the part now" }
        val byId = buildJsonObject {
            put("type", "string")
            if (input.options.isNotEmpty()) put("enum", JsonArray(input.options.map(::JsonPrimitive)))
        }
        val face = input.picks?.takeIf { it != OnModel.PATH }
        return buildJsonObject {
            put(
                "description",
                "${input.about}: one of $named" + face?.let { ", or a ${it.word.lowercase()} as list_faces gives it" }.orEmpty() + ".",
            )
            if (face == null) {
                byId.forEach { (key, value) -> put(key, value) }
            } else {
                put("oneOf", JsonArray(listOf(byId, pickSchema(PickKind.FACE))))
            }
            input.chosen.takeIf { it in input.options }?.let { put("default", it) }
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

    /** How a volume acted on is named, and whether it is let in, in [ToolInput.Targets] as a client gives them. */
    const val VOLUME = "volume"
    const val ACTS = "acts"

    private const val ACTS_ON =
        "Volumes it acts on, by id as read_document gives them, each let in (acts true) or kept out (acts false); left out, those its tool volume meets."
    private const val PICKS_WAITED = "Each as list_faces and list_edges give it, or a part, element, feature or volume by its id."
    private const val PICKS_OR_SELECTED =
        "Each as list_faces and list_edges give it, or a part, element, feature or volume by its id; left out, what is selected."
}
