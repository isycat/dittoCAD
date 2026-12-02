package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private val pretty = Json { prettyPrint = true }

/**
 * [part] saved as a file of format [version], from before version 11 made documents of parts: the part's own fields at
 * the top, beside the format and the version, which a file from before version 5 named only where it was not its
 * build's default ([version] null).
 */
internal fun legacyFile(part: Part, version: Int?): String {
    val saved = DocumentFormat.parse(DocumentFormat.encode(Document.of(part)))
    val fields = saved.getValue("parts").jsonArray.single().jsonObject - "id" - "name"
    val head = mapOf("format" to JsonPrimitive(Document.FORMAT)) + listOfNotNull(version?.let { "version" to JsonPrimitive(it) })
    return pretty.encodeToString(JsonObject.serializer(), JsonObject(head + fields)) + "\n"
}

/**
 * The tree [document]'s file holds, as JSON text a test can search for a key or a value in, as `"z"` or `"apart": true`.
 * Files themselves are YAML (DocumentFormat.encode); JSON is YAML too, so this text reads back as a file does.
 */
internal fun jsonOf(document: Document): String = pretty.encodeToString(JsonObject.serializer(), DocumentFormat.treeOf(document)) + "\n"
