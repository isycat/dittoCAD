package dittocad.exchange.step

import dittocad.exchange.step.StepWriter.Companion.list
import dittocad.exchange.step.StepWriter.Companion.text

/** What a file says of the dittoCAD document embedded in it. */
sealed interface Embedded {
    /** The document, written with the geometry the file still holds. */
    data class Current(val document: String) : Embedded

    /** A document whose geometry the file no longer holds: something changed the solids or their names after dittoCAD wrote it. */
    data object Changed : Embedded
}

/**
 * dittoCAD's document carried inside a STEP file, the `.stepx` form: AP242 user-defined attributes on the product, a
 * representation of descriptive items holding the hash of the geometry the document was written with, then the document's
 * text in pieces. Any reader sees ordinary attributes; dittoCAD uses the document only while the file's geometry hashes
 * the same, so a file another tool changed opens as its geometry and names.
 *
 * The hash is SHA-256 of each solid's structure: an instance hashes its type and attributes, with every reference
 * replaced by the hash of what it refers to, and the solids hash in their order. Numbering, spacing and how a real is
 * spelt leave it alone; any change to a point, a surface, a face, an edge or a name changes it.
 */
object EmbeddedDocument {
    /** The descriptive item holding the geometry's hash. */
    const val GEOMETRY = "dittoCAD geometry"

    /** The descriptive items holding the document's text, in order. */
    const val DOCUMENT = "dittoCAD document"

    /** The record of the items it is held in. */
    private const val ITEM = "DESCRIPTIVE_REPRESENTATION_ITEM"

    /** The prefix the hash is written with, naming how it was made. */
    private const val SHA256 = "sha256:"

    /** The longest piece of the document one item holds: well within what every reader takes in one string. */
    private const val PIECE = 4000

    /** The hash of the solids of [file], as [GEOMETRY] records it. */
    fun geometryHash(file: StepFile): String {
        val hashes = HashMap<Int, String>()
        val solids = file.entities.values.filter { it.has("MANIFOLD_SOLID_BREP") || it.has("BREP_WITH_VOIDS") }.sortedBy { it.id }
        return SHA256 + sha256(solids.joinToString(",") { hashOf(it, file, hashes, HashSet()) }.encodeToByteArray())
    }

    /** The document embedded in [file], current or changed, or null when it holds none. */
    fun read(file: StepFile): Embedded? {
        val items = file.ofType("REPRESENTATION").map { representation ->
            representation.attributes("REPRESENTATION")[1].items().map { file[it] }.filter { it.has("DESCRIPTIVE_REPRESENTATION_ITEM") }
        }.firstOrNull { items -> items.any { it.attributes(ITEM)[0].text() == GEOMETRY } } ?: return null
        val (name, value) = 0 to 1
        val recorded = items.first { it.attributes(ITEM)[name].text() == GEOMETRY }.attributes(ITEM)[value].text()
        if (recorded != geometryHash(file)) return Embedded.Changed
        return Embedded.Current(
            items.filter {
                it.attributes(ITEM)[name].text() == DOCUMENT
            }.joinToString("") { it.attributes(ITEM)[value].text() },
        )
    }

    /** Adds [document] to the file [writer] holds, on the product [definition], recording [hash] as its geometry's. */
    internal fun write(writer: StepWriter, definition: String, hash: String, document: String) {
        val property = writer.add("PROPERTY_DEFINITION", "'user defined attributes'", text("dittoCAD"), definition)
        val items = listOf(writer.add("DESCRIPTIVE_REPRESENTATION_ITEM", text(GEOMETRY), text(hash))) +
            document.chunked(PIECE).map { writer.add("DESCRIPTIVE_REPRESENTATION_ITEM", text(DOCUMENT), text(it)) }
        val context = writer.add("REPRESENTATION_CONTEXT", "''", "''")
        val representation = writer.add("REPRESENTATION", text(DOCUMENT), list(items), context)
        writer.add("PROPERTY_DEFINITION_REPRESENTATION", property, representation)
    }

    private fun hashOf(entity: StepEntity, file: StepFile, hashes: MutableMap<Int, String>, open: MutableSet<Int>): String =
        hashes[entity.id] ?: run {
            if (!open.add(entity.id)) throw StepException("#${entity.id} refers back to itself")
            val canonical = entity.records.entries.sortedBy { it.key }.joinToString(" ") { (type, values) ->
                "$type(${values.joinToString(",") { canonical(it, file, hashes, open) }})"
            }
            open.remove(entity.id)
            sha256(canonical.encodeToByteArray()).also { hashes[entity.id] = it }
        }

    private fun canonical(value: StepValue, file: StepFile, hashes: MutableMap<Int, String>, open: MutableSet<Int>): String = when (value) {
        is StepValue.Text -> text(value.value)
        is StepValue.Number -> StepWriter.real(value.value)
        is StepValue.Integer -> value.value.toString()
        is StepValue.Enumeration -> ".${value.value}."
        is StepValue.Reference -> "@" + hashOf(file[value], file, hashes, open)
        is StepValue.Items -> value.values.joinToString(",", "(", ")") { canonical(it, file, hashes, open) }
        is StepValue.Typed -> "${value.type}(${canonical(value.value, file, hashes, open)})"
        StepValue.Unset -> "$"
        StepValue.Derived -> "*"
    }
}
