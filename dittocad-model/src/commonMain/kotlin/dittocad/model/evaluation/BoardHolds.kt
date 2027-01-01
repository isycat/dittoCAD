package dittocad.model.evaluation

import dittocad.constraints.Reference
import dittocad.constraints.Relation
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.constraints.PartId as Placed

private fun Document.boardOf(part: PartId): AssemblyId? = partsById[part]?.takeIf { it.from?.board != null }?.assembly

internal fun Document.movingWith(part: PartId): Set<PartId> =
    boardOf(part)?.let { boardIndex.members.getValue(it).values.toSet() } ?: setOf(part)

/** Reach each board once, from whichever of its parts the joint or the drag first touches. */
internal class BoardHolds(private val document: Document) {
    private val seen = linkedSetOf<AssemblyId>()

    fun reached(part: PartId): Collection<PartId> {
        val assembly = document.boardOf(part)?.takeIf(seen::add) ?: return emptyList()
        return document.boardIndex.members.getValue(assembly).values
    }

    // The solver reduces these offsets to one rigid placement before it solves the user's joints.
    fun relations(): List<Relation.Fixed> = seen.flatMap { assembly ->
        val members = document.boardIndex.members.getValue(assembly)
        val anchor = members.getValue(null)
        val local = Joining.placementOf(document, anchor).inverse()
        val root = Reference.Point(Placed(anchor.value), Vec3.ZERO)
        members.values.filter { it != anchor }.map { part ->
            Relation.Fixed(root, Reference.Point(Placed(part.value), Vec3.ZERO), local after Joining.placementOf(document, part))
        }
    }
}

internal fun Document.boardRelations(parts: Collection<PartId>): List<Relation.Fixed> {
    val boards = BoardHolds(this)
    parts.forEach { boards.reached(it) }
    return boards.relations()
}
