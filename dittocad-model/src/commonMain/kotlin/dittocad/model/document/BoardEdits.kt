package dittocad.model.document

import dittocad.kernel.math.Transform
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.changedFrom

/** One entry per board and variant in the file, however many times each is placed. */
fun Document.linkedBoards(file: String): List<BoardLink> = boardIndex.placements[file].orEmpty().keys.toList()

fun Document.boardAnchor(assembly: AssemblyId): Part? = boardIndex.members[assembly]?.get(null)?.let(partsById::get)

fun Document.hasBoardFrom(file: String): Boolean = file in boardIndex.placements

/** A cached joint solution still holds the same sets of parts rigidly together. */
fun Document.sameBoardGroups(before: Document): Boolean {
    if (parts === before.parts || (knownBoards != null && knownBoards === before.knownBoards)) return true
    val changed = partsById.changedFrom(before.partsById) ?: return boardIndex.members == before.boardIndex.members
    return changed.all { id -> partsById[id]?.boardMember() == before.partsById[id]?.boardMember() }
}

internal fun Part.boardEditMessage(): String = "$name belongs to a linked board. Open the board or make it independent."

/** A board may move as one, leave as one or become independent as one. Its contents come from its project. */
fun Document.boardChange(next: Document): String? {
    if (snapLinks !== next.snapLinks) {
        val previous = snapLinks.toSet()
        next.snapLinks.firstNotNullOfOrNull { link ->
            partsById[link.handle.part]?.takeIf { it.from?.board != null && link !in previous }?.boardEditMessage()
        }?.let { return it }
    }
    if (parts === next.parts && places === next.places && assemblies === next.assemblies) return null
    val changed = if (parts === next.parts) emptySet() else next.partsById.changedFrom(partsById)
    return insertedIntoBoard(next, changed)?.boardEditMessage()
        ?: affectedBoards(next, changed).firstNotNullOfOrNull { assembly -> boardChange(next, assembly) }
}

private fun Document.affectedBoards(next: Document, changed: Set<PartId>?): Set<AssemblyId> {
    val moved = next.placedSince(this)
    if (changed == null || moved == null || assemblies !== next.assemblies) return boardIndex.members.keys
    return (changed + moved).mapNotNullTo(mutableSetOf()) { id ->
        partsById[id]?.takeIf { it.from?.board != null }?.assembly
    }
}

private fun Document.insertedIntoBoard(next: Document, changed: Set<PartId>?): Part? {
    if (changed?.isEmpty() == true) return null
    if (changed == null) {
        return boardIndex.members.keys.firstNotNullOfOrNull { assembly ->
            next.holding.partsIn(assembly, next.parts).firstOrNull { partsById[it.id]?.assembly != assembly }
        }
    }
    return changed.asSequence().mapNotNull(next.partsById::get).firstOrNull { part ->
        part.assembly != null && part.assembly != partsById[part.id]?.assembly && part.assembly in boardIndex.members
    }
}

private fun Document.boardChange(next: Document, assembly: AssemblyId): String? {
    val members = boardIndex.members.getValue(assembly)
    val anchor = members[null] ?: return "The linked board is missing. Refresh it or make it independent."
    val base = part(anchor)
    return when {
        assemblies === next.assemblies -> changedMembers(next, members.values, anchor)
        assembly !in next.assembliesById -> base.boardEditMessage().takeIf { members.values.any { it in next.partsById } }
        next.assemblies.any { it.parent == assembly } -> base.boardEditMessage()
        else -> changedMembers(next, members.values, anchor)
    }
}

private fun Document.changedMembers(next: Document, members: Collection<PartId>, anchor: PartId): String? {
    val detached = next.partsById[anchor]?.from == null
    val shift = Joining.placementOf(next, anchor) after Joining.placementOf(this, anchor).inverse()
    return members.firstNotNullOfOrNull { id ->
        val before = part(id)
        val expected = if (detached) before.copy(from = null) else before
        val at = shift after Joining.placementOf(this, id)
        if (next.partsById[id] == expected && at.matches(Joining.placementOf(next, id))) null else before.boardEditMessage()
    }
}

private fun Transform.matches(other: Transform): Boolean = translation.distanceTo(other.translation) <= Joining.TOLERANCE &&
    row0.distanceTo(other.row0) <= Joining.TOLERANCE && row1.distanceTo(other.row1) <= Joining.TOLERANCE &&
    row2.distanceTo(other.row2) <= Joining.TOLERANCE
