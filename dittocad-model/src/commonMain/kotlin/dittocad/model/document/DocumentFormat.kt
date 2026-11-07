package dittocad.model.document

import kotlinx.serialization.json.Json

/** The native file format: JSON, written deterministically, so one model always saves to the same bytes. */
object DocumentFormat {
    private val json = Json {
        prettyPrint = true
        classDiscriminator = "kind"
        encodeDefaults = false
        ignoreUnknownKeys = false
    }

    fun encode(document: Document): String = json.encodeToString(Document.serializer(), document) + "\n"

    /** Reads a document; one written by a newer version of the format is refused with the versions named. */
    fun decode(text: String): Document {
        val document = json.decodeFromString(Document.serializer(), text)
        require(document.format == Document.FORMAT) { "not a dittoCAD document (format '${document.format}')" }
        require(document.version <= Document.VERSION) {
            "the document was saved by format version ${document.version}; this build reads up to ${Document.VERSION}"
        }
        return document
    }
}
