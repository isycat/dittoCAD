package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A document written as a folder for version control (owner report 515): the same model as one file, split so that a
 * diff or a merge touches only what changed. The folder holds [ROOT], the document less its parts and assemblies; a
 * folder for each assembly, inside the folder of the assembly it is in, holding [ASSEMBLY]; and a folder for each part,
 * inside its assembly's folder, holding [PART], the part less what it is made of, and one file for each top-level row of
 * the part: an element with every element and feature within it, or a feature of the part itself with the sketches
 * placed in it. [PART] and [ROOT] list their rows', parts' and assemblies' ids in the order the one file holds them, so
 * the folder reads back to the document it was written from, byte for byte as [DocumentFormat.encode] writes it. Folder
 * and file names come from names and ids and say nothing the files do not: a part, an assembly or a row is found by
 * the id its file holds, wherever it lies.
 */
object ProjectFolder {
    /** The extension of the document's own file, which tells it from a document of one file. */
    const val EXTENSION = "dittocad-folder"

    /** The document's own file, at the folder's top: the one a person opens. */
    const val ROOT = "document.$EXTENSION"
    const val ASSEMBLY = "assembly.json"
    const val PART = "part.json"

    /** [document]'s files, each by its place in the folder, folders parted by `/`, in order of their places. */
    fun write(document: Document): Map<String, String> {
        val tree = DocumentFormat.treeOf(document)
        val assemblies = document.assemblies.associateBy { it.id }
        val folders = HashMap<AssemblyId, String>()
        fun folderOf(id: AssemblyId?): String = id?.let { assembly ->
            folders.getOrPut(assembly) {
                val at = assemblies[assembly]
                // An assembly in one that is not there, or in itself, is placed at the top.
                val parent = at?.parent?.takeIf { it != assembly && it in assemblies && assembly !in ancestorsOf(it, assemblies) }
                folderOf(parent) + folderName(at?.name.orEmpty(), assembly.value) + "/"
            }
        } ?: ""
        val partTrees = tree.listed(PARTS)
        val assemblyTrees = tree.listed(ASSEMBLIES)
        val files = listOf(ROOT to tree.withIds(PARTS).withIds(ASSEMBLIES)) +
            document.assemblies.zip(assemblyTrees).map { (assembly, written) -> folderOf(assembly.id) + ASSEMBLY to written } +
            document.parts.zip(partTrees).flatMap { (part, written) ->
                val folder = folderOf(part.assembly?.takeIf { it in assemblies }) + folderName(part.name, part.id.value) + "/"
                listOf(folder + PART to written.withIds(FEATURES).withIds(ELEMENTS)) +
                    rowsOf(part, written).map { (name, row) -> folder + name to row }
            }
        val places = files.map { it.first }
        require(places.size == places.toSet().size) { "two things of the document have the same id: ${places - places.toSet()}" }
        return files.sortedBy { it.first }.associate { (place, written) -> place to DocumentFormat.textOf(written) }
    }

    /**
     * The document [files] hold, each by its place in the folder as [write] gives them, read as [DocumentFormat.decode]
     * reads one file; fails saying what is missing where the files do not make a whole document.
     */
    fun read(files: Map<String, String>): Document {
        val root = requireNotNull(files[ROOT]) { "the folder has no $ROOT" }.let(DocumentFormat::parse)
        val parsed = files.filterKeys { it.endsWith(JSON) }.mapValues { DocumentFormat.parse(it.value) }
        val partFolders = parsed.keys.filter { nameOf(it) == PART }.map { folderOfFile(it) }.toSet()
        val assemblies = parsed.filterKeys { nameOf(it) == ASSEMBLY }.values.associateBy { it.id }
        val parts = partFolders.associate { folder ->
            val part = parsed.getValue(folder + PART)
            val rows = parsed.filterKeys { folderOfFile(it) == folder && nameOf(it) != PART }.values
            part.id to
                part.withRows(FEATURES, rows.flatMap { it.listed(FEATURES) }).withRows(ELEMENTS, rows.flatMap { it.listed(ELEMENTS) })
        }
        val document = root.withListed(PARTS, parts, "part").withListed(ASSEMBLIES, assemblies, "assembly")
        return DocumentFormat.decode(DocumentFormat.textOf(document))
    }

    /**
     * Of [existing], the places of files in the folder, those a write that gave [written] leaves behind: the folder's own
     * files no longer written, as a part's or a row's under a name or in a folder it no longer has. A file the folder
     * does not make, as one a person keeps beside it, is never among them.
     */
    fun stale(existing: Set<String>, written: Set<String>): Set<String> {
        val partFolders = existing.filter { nameOf(it) == PART }.map { folderOfFile(it) }.toSet()
        return existing.filter { place ->
            place !in written && place.endsWith(JSON) && (nameOf(place) == ASSEMBLY || folderOfFile(place) in partFolders)
        }.toSet()
    }

    /** The files of [part]'s top-level rows, each named for its row: written from [tree], the part as the file holds it. */
    private fun rowsOf(part: Part, tree: JsonObject): List<Pair<String, JsonObject>> {
        val features = tree.listed(FEATURES)
        val elements = tree.listed(ELEMENTS)
        val parents = part.elements.associate { it.id to it.parent }
        val sketchParents = part.features.associate { it.id to (it.definition as? SketchFeature)?.sketch?.parent }

        // The top of an element: itself where it has no parent, or one that is not there or leads round to it.
        fun topElement(id: ElementId): ElementId = generateSequence(id) { at -> parents[at]?.takeIf { it in parents } }
            .take(parents.size + 1).let { chain -> chain.firstOrNull { parents[it] == null || parents[it] !in parents } ?: id }
        fun topFeature(id: FeatureId): FeatureId = generateSequence(id) { at -> sketchParents[at]?.takeIf { it in sketchParents } }
            .take(sketchParents.size + 1).let { chain ->
                chain.firstOrNull {
                    sketchParents[it] == null ||
                        sketchParents[it] !in sketchParents
                }
                    ?: id
            }
        val rowOfFeature = part.features.map { feature ->
            feature.element?.takeIf { it in parents }?.let { Row.OfElement(topElement(it)) } ?: Row.OfFeature(topFeature(feature.id))
        }
        val rowOfElement = part.elements.map { Row.OfElement(topElement(it.id)) }
        val names = part.elements.associate { it.id.value to it.name } + part.features.associate { it.id.value to it.name }
        val rows = (rowOfElement + rowOfFeature).distinct()
        return rows.map { row ->
            val held = JsonObject(
                listOfNotNull(
                    elements.filterIndexed { at, _ ->
                        rowOfElement[at] == row
                    }.takeIf { it.isNotEmpty() }?.let { ELEMENTS to JsonArray(it) },
                    features.filterIndexed { at, _ ->
                        rowOfFeature[at] == row
                    }.takeIf { it.isNotEmpty() }?.let { FEATURES to JsonArray(it) },
                ).toMap(),
            )
            folderName(names[row.id].orEmpty(), row.id) + JSON to held
        }
    }

    /** A top-level row of a part, by the id of what heads it. */
    private sealed interface Row {
        val id: String

        data class OfElement(val element: ElementId) : Row {
            override val id: String get() = element.value
        }

        data class OfFeature(val feature: FeatureId) : Row {
            override val id: String get() = feature.value
        }
    }

    private fun ancestorsOf(id: AssemblyId, assemblies: Map<AssemblyId, Assembly>): List<AssemblyId> =
        generateSequence(assemblies[id]?.parent) { assemblies[it]?.parent }.take(assemblies.size).toList()

    /** A name a folder or file may take on any system, its id after it so no two are alike. */
    private fun folderName(name: String, id: String): String =
        (name.replace(UNNAMEABLE, "-").trim().trimEnd('.').take(LONGEST_NAME).trim() + " $id").trim()

    private fun nameOf(place: String): String = place.substringAfterLast('/')

    private fun folderOfFile(place: String): String = place.substring(0, place.lastIndexOf('/') + 1)

    private val JsonObject.id: String get() = getValue(ID).jsonPrimitive.content

    private fun JsonObject.listed(key: String): List<JsonObject> = this[key]?.jsonArray?.map { it.jsonObject }.orEmpty()

    /** This with the things listed at [key] replaced by their ids, in the same place among its keys. */
    private fun JsonObject.withIds(key: String): JsonObject = if (key in
        this
    ) {
        JsonObject(
            mapValues { (at, value) ->
                if (at ==
                    key
                ) {
                    JsonArray(value.jsonArray.map { it.jsonObject.getValue(ID) })
                } else {
                    value
                }
            },
        )
    } else {
        this
    }

    /** This with the ids listed at [key] replaced by the things of [rows] they name. */
    private fun JsonObject.withRows(key: String, rows: List<JsonObject>): JsonObject = withListed(key, rows.associateBy { it.id }, "row")

    private fun JsonObject.withListed(key: String, things: Map<String, JsonObject>, kind: String): JsonObject = if (key in this) {
        JsonObject(
            mapValues { (at, value) ->
                if (at == key) {
                    JsonArray(
                        value.jsonArray.map { id ->
                            requireNotNull(things[id.jsonPrimitive.content]) { "the folder has no $kind ${id.jsonPrimitive.content}" }
                        },
                    )
                } else {
                    value
                }
            },
        )
    } else {
        this
    }

    private const val PARTS = "parts"
    private const val ASSEMBLIES = "assemblies"
    private const val FEATURES = "features"
    private const val ELEMENTS = "elements"
    private const val ID = "id"
    private const val JSON = ".json"
    private const val LONGEST_NAME = 60

    // What no file's name may hold on one system or another.
    private val UNNAMEABLE = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")
}
