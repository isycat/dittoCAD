package dittocad.model.document

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The native file format: JSON, written deterministically, so one model always saves to the same bytes. */
object DocumentFormat {
    private val json = Json {
        prettyPrint = true
        classDiscriminator = "kind"
        encodeDefaults = false
        ignoreUnknownKeys = false
    }

    fun encode(document: Document): String = json.encodeToString(Document.serializer(), document) + "\n"

    /**
     * Reads a document, brought up to this build's version: every field a version adds has a default that reads an
     * older file as it was meant, and a file from before version 11 is one part, the first, with the parameters it
     * held as the part's own. One written by a newer version of the format is refused with the versions named, and
     * one from before version 5 with code features: their programs are in the first slice's language, which no longer
     * runs. Files before version 5 named their version only where it was not their build's default, so a file that
     * names none is from before version 5.
     */
    fun decode(text: String): Document {
        val tree = json.parseToJsonElement(text).jsonObject
        val written = tree[VERSION_KEY]?.jsonPrimitive?.int ?: (SCRIPTS - 1)
        // The version is checked before the rest is read: a newer file may hold kinds this build does not know.
        require(written <= Document.VERSION) {
            "the document was saved by format version $written; this build reads up to ${Document.VERSION}"
        }
        val format = tree[FORMAT_KEY]?.jsonPrimitive?.content ?: Document.FORMAT
        require(format == Document.FORMAT) { "not a dittoCAD document (format '$format')" }
        val document = if (written < PARTS) {
            Document.of(json.decodeFromJsonElement(Part.serializer(), JsonObject(tree - VERSION_KEY - FORMAT_KEY)))
        } else {
            json.decodeFromJsonElement(Document.serializer(), tree)
        }
        val features = document.parts.flatMap { it.features }
        val programs = features.filter { it.definition is FeatureDefinition.Code }.takeIf { written < SCRIPTS }.orEmpty()
        require(programs.isEmpty()) {
            "the code features ${programs.joinToString { "'${it.name}' (${it.id})" }} are programs in the first slice's language, " +
                "which format version $SCRIPTS replaced with Kotlin scripts; they have to be written again as scripts"
        }
        return document.copy(version = Document.VERSION)
    }

    private const val VERSION_KEY = "version"
    private const val FORMAT_KEY = "format"

    /** The version whose code features are Kotlin scripts, and the first to name its version in every file. */
    private const val SCRIPTS = 5

    /** The version whose documents hold parts. */
    private const val PARTS = 11
}
