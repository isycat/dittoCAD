package dittocad.model.document

import dittocad.kernel.math.Transform
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.edited

/** One exported board. Component keys survive renumbering, reordering and edits of their display names. */
class BoardSource(
    val board: String,
    val variant: String?,
    val document: Document,
    val anchor: PartId,
    val components: Map<PartId, String>,
) {
    init {
        require(board.isNotBlank()) { "The board has no key" }
        require(anchor in document.partsById && anchor !in components) { "The board has no distinct base part" }
        require(document.parts.size == components.size + 1 && components.keys.all { it in document.partsById }) {
            "The board and its component list do not match"
        }
        require(components.values.none { it.isBlank() } && components.values.toSet().size == components.size) {
            "Each component on the board needs its own key"
        }
    }

    internal val parts = listOf(anchor) + components.keys

    internal fun localPart(file: String, assembly: AssemblyId, source: PartId, local: PartId): Part {
        val name = document.part(source).name
        val link = DocumentLink(file, source, name, board = BoardLink(board, variant, components[source]))
        return requireNotNull(document.madeOf(source)).copy(id = local, name = name, assembly = assembly, link = null, from = link)
    }
}

internal data class BoardOrigin(val file: String, val link: BoardLink)

internal data class BoardMember(val origin: BoardOrigin, val assembly: AssemblyId, val component: String?)

internal fun Part.boardMember(): BoardMember? {
    val link = from ?: return null
    val board = link.board ?: return null
    return BoardMember(BoardOrigin(link.file, board.copy(component = null)), assembly ?: return null, board.component)
}

private typealias BoardPlacements = Map<AssemblyId, Unit>

/** The assemblies to refresh for one source, and the local identity of each member in each placement. */
internal class BoardIndex(
    val placements: Map<String, Map<BoardLink, BoardPlacements>>,
    val members: Map<AssemblyId, Map<String?, PartId>>,
) {
    fun including(origin: BoardOrigin, assembly: AssemblyId, parts: Map<String?, PartId>, previous: BoardLink?): BoardIndex {
        val linked = members.edited(mapOf(assembly to parts))
        if (previous == origin.link) return BoardIndex(placements, linked)
        val boards = placements[origin.file].orEmpty()
        val changes = buildMap<BoardLink, BoardPlacements?> {
            if (previous != null) {
                val left = boards.getValue(previous).edited(mapOf(assembly to null))
                put(previous, left.takeIf { it.isNotEmpty() })
            }
            put(origin.link, boards[origin.link].orEmpty().edited(mapOf(assembly to Unit)))
        }
        return BoardIndex(placements.edited(mapOf(origin.file to boards.edited(changes))), linked)
    }

    companion object {
        fun of(parts: List<Part>): BoardIndex {
            val entries = parts.mapNotNull { part -> part.boardMember()?.let { it to part.id } }
            return BoardIndex(
                entries.groupBy { it.first.origin.file }.mapValues { (_, rows) ->
                    rows.groupBy({ it.first.origin.link }, { it.first.assembly }).mapValues { it.value.associateWith { Unit } }
                },
                entries.groupBy { it.first.assembly }.mapValues { (_, rows) -> rows.associate { it.first.component to it.second } },
            )
        }
    }
}

/** Even a bare board has an assembly, so its first component can arrive on refresh. */
fun Document.importingBoard(file: String, name: String, source: BoardSource): Pair<Document, AssemblyId> {
    val top = AssemblyId("A$nextAssembly")
    val holder = addingHolder(top, name, emptyList())
    return holder.withBoard(file, source, top, emptyMap()) to top
}

// Repeated sheets share a symbol id, so count even the paths that matched exactly.
private fun Collection<String>.uniqueSymbols(): Map<String, String> = asSequence()
    .filter { it.startsWith("sheet/") }
    .groupBy { it.substringAfterLast('/') }
    .mapNotNull { (symbol, paths) -> paths.singleOrNull()?.let { symbol to it } }
    .toMap()

private class ComponentPaths(private val current: Set<String>) {
    private val bySymbol by lazy { current.uniqueSymbols() }

    fun matching(previous: Map<String?, PartId>): Map<String?, PartId> {
        val exact = previous.filterKeys { it == null || it in current }
        if (exact.size == previous.size) return previous
        val moved = previous.keys.filterNotNull().uniqueSymbols().mapNotNull { (symbol, path) ->
            if (path in current) null else bySymbol[symbol]?.let { it to previous.getValue(path) }
        }
        return exact + moved
    }
}

/** Refresh all placements of just this board and variant. Removed components leave their dependants pointing at the missing ids. */
fun Document.refreshingBoard(file: String, source: BoardSource): Pair<Document, List<PartId>> {
    val placed = boardIndex.placements[file]?.get(BoardLink(source.board, source.variant)) ?: return this to emptyList()
    return replacingBoards(file, source, placed.keys)
}

fun Document.switchingBoard(assembly: AssemblyId, source: BoardSource): Document {
    val link = requireNotNull(boardAnchor(assembly)?.from) { "Assembly $assembly is not linked to a board" }
    return replacingBoards(link.file, source, setOf(assembly)).first
}

private fun Document.replacingBoards(file: String, source: BoardSource, placed: Set<AssemblyId>): Pair<Document, List<PartId>> {
    val paths = ComponentPaths(source.components.values.toSet())
    val members = placed.associateWith { paths.matching(boardIndex.members.getValue(it)) }
    val gone = placed.flatMap { assembly ->
        val found = members.getValue(assembly).values.toSet()
        boardIndex.members.getValue(assembly).values.filterNot { it in found }
    }
    val left = gone.fold(this) { document, id -> document.removingPart(id, keepJoints = true) }
    if (gone.isNotEmpty()) {
        left.boardsCarried = BoardIndex(boardIndex.placements, boardIndex.members.edited(members))
    }
    val refreshed = placed.fold(left) { current, assembly ->
        current.withBoard(file, source, assembly, members.getValue(assembly))
    }
    return refreshed to gone
}

private fun Document.withBoard(file: String, source: BoardSource, assembly: AssemblyId, was: Map<String?, PartId>): Document {
    val members = linkedMapOf<String?, PartId>()
    val changed = source.parts.fold(this) { current, id ->
        val key = source.components[id]
        val (added, local) = was[key]?.let { current to it } ?: current.addingPart(source.document.part(id).name, assembly)
        members[key] = local
        val part = source.localPart(file, assembly, id, local)
        if (added.partsById[local] == part) added else added.updatingPart(local) { part }
    }
    val moved = boardPlaces(source, members, was[null])
    val placed = changed.placing(moved)
    if (placed !== this) {
        val previous = was[null]?.let { partsById[it]?.from?.board }
        val origin = BoardOrigin(file, BoardLink(source.board, source.variant))
        placed.boardsCarried = knownBoards?.including(origin, assembly, members, previous)
    }
    return placed
}

private fun Document.boardPlaces(source: BoardSource, members: Map<String?, PartId>, anchor: PartId?): List<PartPlace> {
    val shift = if (anchor == null) {
        Transform.IDENTITY
    } else {
        Joining.placementOf(this, anchor) after Joining.placementOf(source.document, source.anchor).inverse()
    }
    return source.parts.mapNotNull { id ->
        val local = members.getValue(source.components[id])
        if (local == anchor) return@mapNotNull null
        val target = shift after Joining.placementOf(source.document, id)
        Joining.placeOf(local, target).takeUnless { it == placesByPart[local] }
    }
}
