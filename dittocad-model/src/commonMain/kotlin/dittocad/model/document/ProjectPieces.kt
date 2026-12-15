package dittocad.model.document

import dittocad.model.document.ProjectFiles.ASSEMBLIES
import dittocad.model.document.ProjectFiles.ASSEMBLY
import dittocad.model.document.ProjectFiles.PART
import dittocad.model.document.ProjectFiles.PARTS
import dittocad.model.document.ProjectFiles.id
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * A piece of a project opened by itself (owner, 2026-12-02: the file system is composable): an assembly's file opens
 * that assembly with everything in its directory, a part's file or an element's file opens that part, and nothing else
 * of the project is read but what they name. The project's own file is read for what it holds of the whole (its
 * parameters, and the joints, links, places and patterns between parts); what the piece names outside its directory,
 * as a part an instance is of, a part a joint holds it to, or the assemblies it stands in, is found by the id its
 * directory's name ends with and read alone: a part's directory, an assembly's own file, or the whole directory of an
 * assembly another is an instance of. It is the same document model, holding only what was read: no part or entry is
 * copied, flattened or made up. A thing named that the project does not have fails, saying what and where.
 *
 * Saved, a piece writes back the files it read, and the project's own file with its entries of the whole merged: those
 * about the parts read as the piece has them, every other as it was. No other file is touched.
 */
object ProjectPieces {
    /** A project's files as a piece reads them, by their places under the project's own file, directories parted by `/`. */
    interface Source {
        /** The text of the file at [place]. */
        fun read(place: String): String

        /** What directory [folder] (`""` for the top, else ending in `/`) holds: files by name, directories ending in `/`. */
        fun list(folder: String): List<String>
    }

    /** What opening a piece read: the files, the directory of each part and assembly by its id, and the project's own file. */
    class Piece internal constructor(
        /** The places of the files read, the project's own among them. */
        val files: Set<String>,
        /** The directory of each part and assembly read, by its id. */
        val folders: Map<String, String>,
        internal val top: JsonObject,
    )

    /** A piece's document, what was read to make it, and the id of the assembly or part its file [head]s. */
    class Opened(val document: Document, val piece: Piece, val head: String)

    /** The piece of the project whose own file is at [root] that the file at [piece] heads, read from [source]. */
    fun open(source: Source, root: String, piece: String): Opened {
        val top = DocumentFormat.parse(source.read(root))
        require(ProjectFiles.isRoot(top)) { "$root is not a project's own file" }
        val reading = Reading(source, directoriesOf(source))
        val folder = folderOfFile(piece)
        if (fileName(piece) == ASSEMBLY) reading.assemblyWhole(folder) else reading.part(folder)
        reading.closeOver(top)
        val tree = ProjectFiles.documentOf(top, reading.parsed, some = true)
        val document = JsonObject(
            tree.mapValues { (key, value) ->
                if (key in LISTED || value !is JsonArray) value else JsonArray(value.filter { reading.holds(namedBy(it)) })
            },
        )
        val head = reading.folders.entries.first { it.value == folder }.key
        return Opened(DocumentFormat.decodeTree(document), Piece(reading.parsed.keys + root, reading.folders, top), head)
    }

    /** What saving a piece writes, each file by its place, and the piece it is from then on. */
    class Saved(val files: Map<String, String>, val piece: Piece)

    /**
     * The files [document], opened as [piece], saves to, each by its place: those of its parts and assemblies, where
     * they were read or, for one added, where its assembly is, and the project's own file at [root], whose entries
     * about parts the piece did not read stay as they were.
     */
    fun write(document: Document, piece: Piece, root: String): Saved {
        val written = ProjectFiles.write(document, root, piece.folders)
        val mine = DocumentFormat.parse(written.getValue(root))
        val read = piece.folders.keys
        val merged = JsonObject(
            mine.mapValues { (key, value) ->
                val before = piece.top[key]
                when {
                    key == PARTS || key == ASSEMBLIES -> idsMerged(before, value, read)
                    value is JsonArray && before is JsonArray -> entriesMerged(before, value, read)
                    else -> value
                }
            } + piece.top.filterKeys { it !in mine },
        )
        val files = written + (root to Yaml.write(merged))
        val added = files.filterKeys { place ->
            fileName(place).let { it == PART || it == ASSEMBLY } && folderOfFile(place) !in piece.folders.values
        }.map { (place, text) -> DocumentFormat.parse(text).id to folderOfFile(place) }
        val folders = (piece.folders + added).filterValues { folder -> files.keys.any { folderOfFile(it) == folder } }
        return Saved(files, Piece(files.keys, folders, merged))
    }

    /** Of the files [piece] read, those a save that wrote [written] leaves behind: a part's, an element's taken away. */
    fun stale(piece: Piece, written: Set<String>): Set<String> = piece.files.filter { it !in written }.toSet()

    /** [before]'s ids with those [read] that [after] no longer lists taken out, and those it adds put after. */
    private fun idsMerged(before: JsonElement?, after: JsonElement, read: Set<String>): JsonElement {
        val now = after.jsonArray.map { (it as JsonPrimitive).content }
        val kept = (before as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty().filter { it !in read || it in now }
        return JsonArray((kept + now.filter { it !in kept }).map(::JsonPrimitive))
    }

    /** [before]'s entries, those about what was [read] given as [after] has them, in their places; any more after. */
    private fun entriesMerged(before: JsonArray, after: JsonArray, read: Set<String>): JsonArray {
        val mine = after.iterator()
        val merged = before.mapNotNull { entry ->
            val named = namedBy(entry)
            when {
                named.isNotEmpty() && named.none { it in read } -> entry
                mine.hasNext() -> mine.next()
                else -> null
            }
        }
        return JsonArray(merged + mine.asSequence().toList())
    }

    /** What reading a piece holds so far, and reads more of as what it holds names more. */
    private class Reading(private val source: Source, private val directories: Map<String, String>) {
        val parsed = LinkedHashMap<String, JsonObject>()
        val folders = LinkedHashMap<String, String>()
        private val whole = LinkedHashSet<String>()

        fun holds(ids: Set<String>) = ids.all { it in folders }

        fun part(folder: String) {
            if (folder in folders.values && parsed.containsKey(folder + PART)) return
            source.list(folder).filter { it.endsWith(".${ProjectFiles.EXTENSION}") }.forEach { read(folder + it) }
            parsed[folder + PART]?.let { folders[it.id] = folder } ?: throw IllegalArgumentException("$folder holds no $PART")
        }

        fun assembly(folder: String) {
            if (!parsed.containsKey(folder + ASSEMBLY)) read(folder + ASSEMBLY)
            folders[parsed.getValue(folder + ASSEMBLY).id] = folder
        }

        fun assemblyWhole(folder: String) {
            if (!whole.add(folder)) return
            assembly(folder)
            source.list(folder).filter { it.endsWith("/") }.forEach { inner ->
                val names = source.list(folder + inner)
                when {
                    PART in names -> part(folder + inner)
                    ASSEMBLY in names -> assemblyWhole(folder + inner)
                }
            }
        }

        /** Reads what the files read and [top]'s entries about them name, until they name nothing more. */
        fun closeOver(top: JsonObject) {
            val entries = top.filterKeys { it !in LISTED }.values.filterIsInstance<JsonArray>().flatten()
            do {
                val before = parsed.size
                val wanted = parsed.values.flatMap(::refsOf) +
                    entries.filter { entry -> namedBy(entry).any { it in folders } }.flatMap(::refsOf)
                wanted.filter { (id, all) -> id !in folders || (all && !id.startsWith(PART_ID) && directoryOf(id) !in whole) }
                    .forEach { (id, all) ->
                        val folder = directoryOf(id)
                        when {
                            id.startsWith(PART_ID) -> part(folder)
                            all -> assemblyWhole(folder)
                            else -> assembly(folder)
                        }
                    }
            } while (parsed.size > before)
        }

        private fun directoryOf(id: String): String =
            directories[id] ?: throw IllegalArgumentException("the project has no directory for $id, which the piece opened names")

        private fun read(place: String) {
            parsed[place] = DocumentFormat.parse(source.read(place))
        }
    }

    /**
     * The directory of every part and assembly in the project, by its id: its name ends with `_` and its id, as
     * [ProjectFiles.nameOf] gives it. Only directory names are listed; no file is read.
     */
    private fun directoriesOf(source: Source): Map<String, String> {
        val found = LinkedHashMap<String, String>()
        fun walk(folder: String) {
            source.list(folder).filter { it.endsWith("/") }.forEach { inner ->
                ID_IN_NAME.find(inner)?.let { found[it.groupValues[1].uppercase()] = folder + inner }
                walk(folder + inner)
            }
        }
        walk("")
        return found
    }

    /** The parts and assemblies [tree] names, each with whether all of an assembly is wanted, as an instance of it does. */
    private fun refsOf(tree: JsonElement): List<Pair<String, Boolean>> = buildList {
        fun walk(element: JsonElement, key: String?) {
            when (element) {
                is JsonObject -> if (FILE !in element) element.forEach { (inner, value) -> walk(value, inner) }
                is JsonArray -> element.forEach { walk(it, key) }
                is JsonPrimitive -> if (element.isString && key in NAMING && ID.matches(element.content)) {
                    add(element.content to (key !in STANDS_IN))
                }
            }
        }
        walk(tree, null)
    }

    /** The ids of the parts and assemblies an entry of the project's own file names. */
    private fun namedBy(entry: JsonElement): Set<String> = refsOf(entry).map { it.first }.toSet()

    // Keys under which a stored part or assembly id stands: a joint's, a link's or a place's part, an instance's or a
    // pattern's source, a part's assembly, an assembly's parent. Element, feature and sketch point ids never match ID.
    private val NAMING = setOf("part", "source", "sources", "assembly", "parent")

    // An assembly named only as where a thing stands is read alone, not with all in it.
    private val STANDS_IN = setOf("assembly", "parent")
    private val ID = Regex("[PA][0-9]+")
    private val ID_IN_NAME = Regex("_([pa][0-9]+)(?:-[0-9]+)?/$")
    private val LISTED = setOf(PARTS, ASSEMBLIES)
    private const val PART_ID = "P"

    // A link to another document's part names it by its file: not a part of this project.
    private const val FILE = "file"
}
