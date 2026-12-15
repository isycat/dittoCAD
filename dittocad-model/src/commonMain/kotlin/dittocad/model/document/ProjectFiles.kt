package dittocad.model.document

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A document saved as a project for version control (owner report 515, decision 16): the same model as one file, split
 * so a diff or a merge touches only what changed. Every file is a `.dittocad` file of YAML ([Yaml]), nothing else.
 *
 * - The project's own file, at the top: [ROOT], or `<name>.dittocad` (both supported), the document less its parts and
 *   assemblies, with the header `project: true` ([DocumentFormat.PROJECT_KEY]) that tells it from a document's file.
 * - A directory for each assembly, inside the one of the assembly it is in, holding [ASSEMBLY].
 * - A directory for each part, inside its assembly's, holding [PART], the part less what it is made of, and one file
 *   for each top-level element of the part, with every element and feature within it, or feature of the part itself,
 *   with the sketches placed in it.
 *
 * [PART] and the project's file list the ids of their top-level elements and features, parts and assemblies in the order the one file holds them, so
 * the project reads back to the document it was written from, as [DocumentFormat.encode] writes it.
 *
 * Names are safe and never collide (owner, 2026-12-02): a part's, an assembly's or an element's is a slug of its name, ASCII
 * lowercase letters and digits joined by `-`, then `_` and its id the same way ([nameOf]), so no name can climb out of
 * the project, be a reserved device name, hold a quote, a space or a separator, or differ from another by case alone.
 * The fixed names hold no `_`, so no generated name is ever one of them; two things whose ids make the same name in one
 * directory are told apart by a number after the second. A part, an assembly or an element is found by the id its file
 * holds, never by its name.
 *
 * An assembly's, a part's or an element's file opens that piece of the project by itself ([ProjectPieces]).
 */
object ProjectFiles {
    const val EXTENSION = "dittocad"

    /** The project's own file by default (decision 16); `<name>.dittocad` is the other name it may have. */
    const val ROOT = "project.$EXTENSION"
    const val ASSEMBLY = "assembly.$EXTENSION"
    const val PART = "part.$EXTENSION"

    /**
     * [document]'s files, the project's own named [root], each by its place in the project, directories parted by `/`.
     * A part or an assembly [placed] names, by its id, keeps the directory it has there ([ProjectPieces]); every other
     * is placed as its assembly says.
     */
    fun write(document: Document, root: String = ROOT, placed: Map<String, String> = emptyMap()): Map<String, String> {
        val tree = DocumentFormat.treeOf(document)
        val assemblies = document.assemblies.associateBy { it.id }
        val names = Names()
        placed.values.forEach { folder -> names.take(folderOfFile(folder.removeSuffix("/")), fileName(folder.removeSuffix("/"))) }
        val folders = LinkedHashMap<AssemblyId, String>()
        fun folderOf(id: AssemblyId?): String = id?.let { assembly ->
            folders.getOrPut(assembly) {
                placed[assembly.value]?.let { return@getOrPut it }
                val at = assemblies[assembly]
                // An assembly in one that is not there, or in itself, is placed at the top.
                val parent = at?.parent?.takeIf { it != assembly && it in assemblies && assembly !in ancestorsOf(it, assemblies) }
                folderOf(parent).let { up -> up + names.free(up, nameOf(at?.name.orEmpty(), assembly.value)) + "/" }
            }
        } ?: ""
        val partTrees = tree.listed(PARTS)
        val assemblyTrees = tree.listed(ASSEMBLIES)
        val files = listOf(root to headed(tree.withIds(PARTS).withIds(ASSEMBLIES))) +
            document.assemblies.zip(assemblyTrees).map { (assembly, written) -> folderOf(assembly.id) + ASSEMBLY to written } +
            document.parts.zip(partTrees).flatMap { (part, written) ->
                val up = folderOf(part.assembly?.takeIf { it in assemblies })
                val folder = placed[part.id.value] ?: (up + names.free(up, nameOf(part.name, part.id.value)) + "/")
                listOf(folder + PART to written.withIds(FEATURES).withIds(ELEMENTS)) +
                    rowsOf(part, written).map { (name, row) -> folder + names.free(folder, name) + ".$EXTENSION" to row }
            }
        return files.sortedBy { it.first }.associate { (place, written) -> place to Yaml.write(written) }
    }

    /**
     * The document [files] hold, each by its place in the project as [write] gives them, the project's own file at
     * [root]; fails saying what is missing where the files do not make a whole document.
     */
    fun read(files: Map<String, String>, root: String = ROOT): Document {
        val top = DocumentFormat.parse(requireNotNull(files[root]) { "the project has no $root" })
        require(isRoot(top)) { "$root is not a project's own file" }
        val parsed = own(files.keys, root).filter { it != root }.associateWith { DocumentFormat.parse(files.getValue(it)) }
        return DocumentFormat.decodeTree(documentOf(top, parsed))
    }

    /**
     * The document's tree the project's own file [top] and the [parsed] files of its parts and assemblies make, each by
     * its place; the parts and assemblies [top] lists and none of these hold are left out where [some], else missing.
     */
    internal fun documentOf(top: JsonObject, parsed: Map<String, JsonObject>, some: Boolean = false): JsonObject {
        val partFolders = parsed.keys.filter { fileName(it) == PART }.map { folderOfFile(it) }.toSet()
        val assemblies = parsed.filterKeys { fileName(it) == ASSEMBLY }.values.associateBy { it.id }
        val parts = partFolders.associate { folder ->
            val part = parsed.getValue(folder + PART)
            val rows = parsed.filterKeys { folderOfFile(it) == folder && fileName(it) != PART }.values
            part.id to
                part.withRows(FEATURES, rows.flatMap { it.listed(FEATURES) }).withRows(ELEMENTS, rows.flatMap { it.listed(ELEMENTS) })
        }
        return JsonObject(top - DocumentFormat.PROJECT_KEY)
            .withListed(PARTS, parts, "part", some).withListed(ASSEMBLIES, assemblies, "assembly", some)
    }

    /**
     * Of [places], every file in a directory, those of the project whose own file is [root]: that file, each [ASSEMBLY],
     * and every `.dittocad` file in a directory holding a [PART]. A file a person keeps beside them is never one.
     */
    fun own(places: Collection<String>, root: String = ROOT): Set<String> {
        val dittocad = places.filter { it.endsWith(".$EXTENSION") }
        val partFolders = dittocad.filter { fileName(it) == PART }.map { folderOfFile(it) }.toSet()
        return dittocad.filter { it == root || fileName(it) == ASSEMBLY || ('/' in it && folderOfFile(it) in partFolders) }.toSet()
    }

    /**
     * Of [existing], the places of files in the project, those a write that gave [written] leaves behind: the project's
     * own files no longer written, as a part's or an element's under a name or in a directory it no longer has. A file the
     * project does not make, as one a person keeps beside it, or a document's file at its top, is never among them.
     */
    fun stale(existing: Set<String>, written: Set<String>): Set<String> =
        own(existing, root = "").filter { it !in written && '/' in it }.toSet()

    /** Whether [tree], as [DocumentFormat.parse] reads a file, is a project's own file: its header says so. */
    fun isRoot(tree: JsonObject): Boolean = tree[DocumentFormat.PROJECT_KEY] == JsonPrimitive(true)

    /**
     * Whether the file [text] begins with says it is a project's own file, read from its header alone, the first lines,
     * as [write] puts it there: so a directory's files are told apart without reading them whole.
     */
    fun saysProject(text: String): Boolean = text.lineSequence().takeWhile(::isHeadLine).any { it.trimEnd() == HEADER }

    /**
     * Whether [line] is one of a file's head: the plain `key: value` lines it starts with, as format, version and the
     * project header, before the first that holds anything else. So a file's head is read alone, never the whole file.
     */
    fun isHeadLine(line: String): Boolean = HEAD_LINE.matches(line)

    /** Where a directory's project file is, of the `.dittocad` files at its top. */
    sealed interface Root {
        /** The project's own file is [name]. */
        data class At(val name: String) : Root

        /** No file there says it is a project's. */
        data object None : Root

        /** Several files say so, none of them [ROOT]: which is meant is asked, never guessed. */
        data class Choose(val names: List<String>) : Root
    }

    /**
     * The project's own file among [names], the `.dittocad` files at a directory's top, each read by [saysProject]
     * (FEAT-22): [ROOT] where it says it is, else the one other file that says it is; several, the user chooses.
     */
    fun rootOf(names: Collection<String>, saysProject: (String) -> Boolean): Root {
        val projects = names.filter { it.endsWith(".$EXTENSION") && '/' !in it }.sorted().filter(saysProject)
        return when {
            ROOT in projects -> Root.At(ROOT)
            projects.size == 1 -> Root.At(projects.single())
            projects.isEmpty() -> Root.None
            else -> Root.Choose(projects)
        }
    }

    /**
     * The file name a thing named [name] with id [id] takes, without its extension: the slug of its name, `_`, and the
     * slug of its id, so "Pignon d'avance Nø28" with id F1 is `pignon-d-avance-n-28_f1`.
     */
    fun nameOf(name: String, id: String): String = slug(name).take(LONGEST_NAME).trimEnd('-') + "_" + slug(id).ifEmpty { "x" }

    /** [text] as lowercase ASCII letters and digits, each run of anything else one `-`, none at either end. */
    private fun slug(text: String): String = buildString {
        text.lowercase().forEach { c ->
            if (c in 'a'..'z' || c in '0'..'9') {
                append(c)
            } else if (isNotEmpty() && last() != '-') {
                append('-')
            }
        }
    }.trim('-')

    /** The names given in each directory, so none is given twice there. */
    private class Names {
        private val taken = LinkedHashMap<String, MutableSet<String>>()

        /** [name] in [folder] kept as it is, so nothing new is given it. */
        fun take(folder: String, name: String) {
            taken.getOrPut(folder) { LinkedHashSet() } += name
        }

        /** [wanted] in [folder], or with a number after it where that is taken. */
        fun free(folder: String, wanted: String): String {
            val used = taken.getOrPut(folder) { LinkedHashSet() }
            val name = generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted-$it" }.first { it !in used }
            used += name
            return name
        }
    }

    /** [tree], the project's own file, with the header after its format and version. */
    private fun headed(tree: JsonObject): JsonObject {
        val (first, rest) = tree.entries.partition { it.key == FORMAT || it.key == VERSION }
        val entries = LinkedHashMap<String, JsonElement>()
        first.forEach { entries[it.key] = it.value }
        entries[DocumentFormat.PROJECT_KEY] = JsonPrimitive(true)
        rest.forEach { entries[it.key] = it.value }
        return JsonObject(entries)
    }

    /** The files of [part]'s top-level rows, each by its name without extension: written from [tree], the part as one file holds it. */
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
                chain.firstOrNull { sketchParents[it] == null || sketchParents[it] !in sketchParents } ?: id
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
            nameOf(names[row.id].orEmpty(), row.id) to held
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

    internal val JsonObject.id: String get() = getValue(ID).jsonPrimitive.content

    private fun JsonObject.listed(key: String): List<JsonObject> = this[key]?.jsonArray?.map { it.jsonObject }.orEmpty()

    /** This with the things listed at [key] replaced by their ids, in the same place among its keys. */
    private fun JsonObject.withIds(key: String): JsonObject = if (key !in this) {
        this
    } else {
        JsonObject(mapValues { (at, value) -> if (at == key) JsonArray(value.jsonArray.map { it.jsonObject.getValue(ID) }) else value })
    }

    /** This with the ids listed at [key] replaced by the things of [rows] they name. */
    private fun JsonObject.withRows(key: String, rows: List<JsonObject>): JsonObject = withListed(key, rows.associateBy { it.id }, "row")

    private fun JsonObject.withListed(key: String, things: Map<String, JsonObject>, kind: String, some: Boolean = false): JsonObject =
        if (key !in this) {
            this
        } else {
            JsonObject(
                mapValues { (at, value) ->
                    if (at != key) {
                        value
                    } else {
                        JsonArray(
                            value.jsonArray.mapNotNull { id ->
                                things[id.jsonPrimitive.content].also { found ->
                                    require(some || found != null) { "the project has no $kind ${id.jsonPrimitive.content}" }
                                }
                            },
                        )
                    }
                },
            )
        }

    internal const val PARTS = "parts"
    internal const val ASSEMBLIES = "assemblies"
    private const val FEATURES = "features"
    private const val ELEMENTS = "elements"
    private const val ID = "id"
    private const val FORMAT = "format"
    private const val VERSION = "version"
    private const val HEADER = "project: true"
    private val HEAD_LINE = Regex("[A-Za-z]+: [^ ].*")
    private const val LONGEST_NAME = 40
}

/** The name of the file at [place] in a project, without its directories. */
internal fun fileName(place: String): String = place.substringAfterLast('/')

/** The directory of the file at [place] in a project, ending in `/`, or `""` at its top. */
internal fun folderOfFile(place: String): String = place.substring(0, place.lastIndexOf('/') + 1)
