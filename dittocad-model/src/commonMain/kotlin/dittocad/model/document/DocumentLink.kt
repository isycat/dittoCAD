package dittocad.model.document

import dittocad.model.evaluation.edited
import kotlinx.serialization.Serializable

/**
 * What makes a part an import of part [part] of the document in [file], named [name] there (report 516). The part holds
 * what the source was made of when it was last refreshed, so the document opens without the other file; only its
 * parameters' values are its own, kept in [values] by name over the source's ("parameters must be supported through
 * imports").
 */
@Serializable
data class DocumentLink(
    val file: String,
    val part: PartId,
    val name: String,
    val values: Map<String, String> = emptyMap(),
    val board: BoardLink? = null,
)

/** Persistent keys in the project. A null component is the board itself. */
@Serializable
data class BoardLink(val board: String, val variant: String? = null, val component: String? = null)

fun Document.hasImportsFrom(file: String): Boolean = importsByFile[file].isNotEmpty()

/** Only membership changes invalidate a file's watch. A component moving within its board keeps the same index. */
internal class ImportedParts(private val members: Map<String, Map<PartId, Unit>>) {
    val files by lazy { members.keys.toList() }

    operator fun get(file: String): Set<PartId> = members[file].orEmpty().keys

    fun withSource(id: PartId, before: String?, after: String?): ImportedParts {
        if (before == after) return this
        val changes = buildMap<String, Map<PartId, Unit>?> {
            if (before != null) {
                val left = members.getValue(before).edited(mapOf(id to null))
                put(before, left.takeIf { it.isNotEmpty() })
            }
            if (after != null) put(after, members[after].orEmpty().edited(mapOf(id to Unit)))
        }
        return ImportedParts(members.edited(changes))
    }

    companion object {
        fun of(parts: List<Part>): ImportedParts {
            val files = mutableMapOf<String, MutableMap<PartId, Unit>>()
            parts.forEach { part ->
                part.from?.let { files.getOrPut(it.file) { mutableMapOf() }[part.id] = Unit }
            }
            return ImportedParts(files)
        }
    }
}

/**
 * The document with part [part] of [source], the document in [file], imported into [assembly] as a part of its own kept
 * linked to it: made as the source part is made, with the source document's parameters it reads given to it as its own.
 * Null where [source] has no such part.
 */
fun Document.importingPart(file: String, source: Document, part: PartId, assembly: AssemblyId? = null): Pair<Document, PartId>? {
    val made = source.madeOf(part) ?: return null
    val (added, id) = addingPart(source.part(part).name, assembly)
    val link = DocumentLink(file, part, source.part(part).name)
    return added.updatingPart(id) { it.takingFrom(made, link) } to id
}

/**
 * The document with each part imported from [file] made again as [source], the document now in that file, makes it: its
 * features, elements and parameters the source's, the values set here kept where the source still has the parameter.
 * Each part whose source is no longer there is left as it was and named in the second of the pair.
 */
fun Document.refreshingImports(file: String, source: Document): Pair<Document, List<PartId>> {
    val gone = mutableListOf<PartId>()
    val refreshed = importsByFile[file].fold(this) { document, id ->
        val part = part(id)
        val link = part.from?.takeIf { it.board == null } ?: return@fold document
        val found = source.partFor(link) ?: return@fold document.also { gone += part.id }
        val made = source.madeOf(found.id) ?: return@fold document.also { gone += part.id }
        document.updatingPart(part.id) { it.takingFrom(made, link.copy(part = found.id, name = found.name)) }
    }
    return refreshed to gone
}

/**
 * The part of this document, the source of [link], that [link] imports: the part it names by id where its name is still
 * the one last read, else the one part named so, as a STEP file read again numbers its parts in its own order, else the
 * part of that id, renamed since.
 */
private fun Document.partFor(link: DocumentLink): Part? {
    val byId = partsById[link.part]
    return byId?.takeIf { it.name == link.name } ?: parts.singleOrNull { it.name == link.name } ?: byId
}

/** The document with every part imported from [file] imported from [moved] instead, the same file found at another place. */
fun Document.relinkingImports(file: String, moved: String): Document = importsByFile[file].fold(this) { document, id ->
    document.updatingPart(id) { part -> part.copy(from = requireNotNull(part.from).copy(file = moved)) }
}

/**
 * The document with each of [parts] imported from another document made a part of this one's own: it keeps everything it
 * holds, its features, elements, parameters with the values set here, its name and where it stands, and follows its file
 * no more.
 */
fun Document.makingImportsLocal(parts: Collection<PartId>): Document {
    val selected = parts.mapNotNull { partsById[it]?.takeIf { part -> part.from != null } }
    val boards = selected.mapNotNull { part -> part.assembly?.takeIf { part.from?.board != null } }.toSet()
    val members = boards.flatMap { boardIndex.members.getValue(it).values }
    return (selected.map { it.id } + members).distinct().fold(this) { document, id ->
        document.updatingPart(id) { it.copy(from = null) }
    }
}

/** The parts imported from other documents in [assembly] or any assembly within it. */
fun Document.importsWithin(assembly: AssemblyId): List<PartId> {
    val within = generateSequence(setOf(assembly)) { held -> held + assemblies.filter { it.parent in held }.map { it.id } }
        .zipWithNext().first { (a, b) -> a == b }.first
    return parts.filter { it.from != null && it.assembly in within }.map { it.id }
}

/**
 * Why [next] may not replace this part, imported from another document: what it is made of is the other document's, so
 * only its name, its place and its parameters' values may change. Null where the change may be made, or it is no import.
 */
fun Part.importChanged(next: Part): String? {
    val link = from ?: return null
    if (link.board != null) return boardEditMessage().takeUnless { next == this || next == copy(from = null) }
    val made = { part: Part -> part.copy(name = "", assembly = null, parameters = emptyList(), from = null) }
    val sameParameters = parameters.map { it.name } == next.parameters.map { it.name }
    // Made a part of this document's own, it keeps all it held.
    val sameLink = next.from?.let { it.file == link.file && it.part == link.part } ?: true
    if (made(this) == made(next) && sameParameters && sameLink) return null
    return "$name is imported from ${link.name}: open that document to change it"
}

/** [next], a change of this imported part, with the values it gives its parameters kept as its own over the source's. */
fun Part.keepingImportValues(next: Part): Part {
    val link = next.from ?: return next
    val changed = next.parameters.filter { parameter ->
        parameters.firstOrNull { it.name == parameter.name }?.expression !=
            parameter.expression
    }
    return if (changed.isEmpty()) {
        next
    } else {
        next.copy(
            from = link.copy(
                values = link.values + changed.associate {
                    it.name to it.expression
                },
            ),
        )
    }
}

/** What part [part] of this document is made of, followed through linked instances, with the parameters it reads; null where it has none. */
internal fun Document.madeOf(part: PartId): Part? {
    val byId = partsById
    val made = generateSequence(byId[part] ?: return null) { at -> at.link?.source?.let(byId::get)?.takeIf { it != at } }
        .take(parts.size + 1).last()
    // The document's parameters become the part's own, those it gives itself over them.
    val own = made.parameters.map { it.name }.toSet()
    return made.copy(parameters = parameters.filter { it.name !in own } + made.parameters)
}

/** This part made as [made] is, linked by [link], keeping its own id, name, place and the values [link] sets. */
private fun Part.takingFrom(made: Part, link: DocumentLink): Part = copy(
    parameters = made.parameters.map { parameter -> link.values[parameter.name]?.let { parameter.copy(expression = it) } ?: parameter },
    features = made.features,
    nextFeature = made.nextFeature,
    elements = made.elements,
    nextElement = made.nextElement,
    link = null,
    from = link.copy(values = link.values.filterKeys { name -> made.parameters.any { it.name == name } }),
)

/**
 * The document with every part of [source], the document in [file] named [name], imported into a new assembly named so,
 * each kept linked to it, in its sub-assemblies as the source nests them, standing where the source places it, with the
 * joints between them; the assembly's id. One part alone is imported as a part, at the document's own level, and no
 * assembly is made: the id is then null.
 */
fun Document.importingDocument(file: String, name: String, source: Document): Pair<Document, AssemblyId?> {
    if (source.parts.size == 1 && source.assemblies.isEmpty()) return importingParts(file, source, emptyMap(), null) to null
    val top = AssemblyId("A$nextAssembly")
    // Each of the source's assemblies a new one, nested as there, the top one holding what the source's own level holds.
    val mapped = source.assemblies.mapIndexed { index, assembly -> assembly.id to AssemblyId("A${nextAssembly + 1 + index}") }.toMap()
    val made = source.assemblies.map { assembly ->
        Assembly(
            mapped.getValue(assembly.id),
            assembly.name,
            assembly.parent?.let(mapped::get) ?: top,
            assembly.link?.let { link -> mapped[link.source]?.let { link.copy(source = it) } },
        )
    }
    // Its parts and places carried on, the assemblies added: what holds which part is found again for them.
    val holder = addingHolder(top, name, made)
    return holder.importingParts(file, source, mapped, top) to top
}

internal fun Document.addingHolder(top: AssemblyId, name: String, made: List<Assembly>): Document =
    copy(assemblies = assemblies + Assembly(top, name) + made, nextAssembly = nextAssembly + 1 + made.size).also { held ->
        if (partsMapped) held.partsCarried = partsById
        held.placesCarried = partPlaces
        carryPlacesTo(held)
        carryIndexesTo(held)
    }

/** The document with every part of [source] imported, each into the assembly [mapped] gives its own, else [top]. */
private fun Document.importingParts(file: String, source: Document, mapped: Map<AssemblyId, AssemblyId>, top: AssemblyId?): Document {
    val ids = LinkedHashMap<PartId, PartId>()
    val imported = source.parts.fold(this) { document, part ->
        val (added, id) = document.importingPart(file, source, part.id, part.assembly?.let(mapped::get) ?: top) ?: return@fold document
        ids[part.id] = id
        val place = source.places.firstOrNull { it.part == part.id }?.copy(part = id)
        if (place == null) added else added.placing(listOf(place))
    }
    // The joints between them hold them here as there.
    val joints = source.joints.mapNotNull { joint ->
        val (a, b) = (ids[joint.a.part] ?: return@mapNotNull null) to (ids[joint.b.part] ?: return@mapNotNull null)
        joint.copy(a = joint.a.copy(part = a), b = joint.b.copy(part = b))
    }
    return imported.joining(joints)
}
