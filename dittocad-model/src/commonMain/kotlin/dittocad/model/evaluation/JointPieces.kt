package dittocad.model.evaluation

import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.Motion
import dittocad.constraints.Placement
import dittocad.constraints.Relation
import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.constraints.PartId as Placed

/**
 * A document's joints as [Joining.placed] places them, piece by piece: each piece the parts its joints relate to each
 * other, solved on its own, [held] the part held fast for the others to be placed from, every part no joint relates
 * held where it stands. The solver places every piece of a whole on its own just so, so the pieces placed together are
 * the whole placed. Kept with the [Joined] they make, for [placedAgain] to place again only the pieces of parts placed
 * elsewhere since.
 */
internal class JointPieces private constructor(
    private val joints: List<Joint>,
    private val held: PartId?,
    private val pieceOf: Map<PartId, Piece>,
) {
    /** A piece placed: its parts, its joints by their place among the document's, how it was solved, and the joints it found redundant. */
    private class Piece(val parts: Set<PartId>, val joints: List<Int>, val solved: Placement.Solved, val redundant: Set<Int>)

    /**
     * The placing [previous] of a document carried on to [document], that document with only the parts [moved] placed
     * elsewhere: the pieces holding them solved again where the parts now stand, every other placement, freedom and
     * motion as [previous] has it. Null where a piece then clashes, or the document's joints are not those placed, when
     * every joint is placed again.
     */
    fun placedAgain(document: Document, made: Made, previous: Joined, moved: Set<PartId>): Joined? {
        if (document.joints !== joints) return null
        val again = moved.mapNotNull(pieceOf::get).distinct()
        val changes = HashMap<PartId, Transform>()
        for (part in moved) changes[part] = Joining.placementOf(document, part)
        val pieces = HashMap<PartId, Piece>()
        var freedom = previous.freedom
        val motions = HashMap<PartId, List<Motion>?>()
        val redundant = HashSet(previous.redundant)
        for (was in again) {
            val relations = JointHolds(made).let { holds ->
                was.joints.flatMap { index ->
                    val joint = joints[index]
                    holds.relationsOf(index, joint, listOf(joint.a.part, joint.b.part).associateWith { Joining.placementOf(document, it) })
                }
            }
            val piece = solved(document, was.parts, relations, held) ?: return null
            piece.parts.forEach { pieces[it] = piece }
            changes += piece.solved.placements.mapKeys { PartId(it.key.value) }
            freedom += piece.solved.freedom - was.solved.freedom
            was.parts.forEach { motions[it] = null }
            piece.solved.motions.forEach { (part, ways) -> motions[PartId(part.value)] = ways }
            redundant -= was.redundant
            redundant += piece.redundant
        }
        return Joined(
            previous.placements.edited(changes),
            previous.problems,
            freedom,
            previous.motions.edited(motions),
            redundant,
        ).also { it.pieces = JointPieces(joints, held, pieceOf.edited(pieces)) }
    }

    companion object {
        /** No joint relating any parts of [document]. */
        fun none(document: Document) = JointPieces(document.joints, null, emptyMap())

        /**
         * [document]'s parts placed as [Joining.placed] places them, starting from [start], its joints' [relations] by
         * their place among them, the parts [grounded] held, [problems] those its joints were made with: piece by piece,
         * kept so. Null where a piece clashes, when the whole is placed at once to say which joints clash.
         */
        fun placed(
            document: Document,
            start: Map<PartId, Transform>,
            relations: List<Pair<Int, Relation>>,
            grounded: Set<Placed>,
            problems: Map<Int, Problem>,
        ): Joined? {
            val sets = HashMap<PartId, PartId>()
            fun of(part: PartId): PartId {
                var at = part
                while (sets.getOrPut(at) { at } != at) at = sets.getValue(at)
                return at
            }
            for ((_, relation) in relations) {
                val ends = relation.references.map { PartId(it.part.value) }
                ends.drop(1).forEach { sets[of(it)] = of(ends.first()) }
            }
            val byRoot = LinkedHashMap<PartId, MutableList<Pair<Int, Relation>>>()
            for (related in relations) byRoot.getOrPut(of(PartId(related.second.references.first().part.value)), ::ArrayList) += related
            val partsOf = sets.keys.groupBy(::of)
            val held = grounded.map { PartId(it.value) }.firstOrNull { it in sets }
            val pieceOf = HashMap<PartId, Piece>()
            for ((root, related) in byRoot) {
                val piece = solved(document, partsOf.getValue(root).toSet(), related, held, start) ?: return null
                piece.parts.forEach { pieceOf[it] = piece }
            }
            val placements = LinkedHashMap(start)
            val motions = HashMap<PartId, List<Motion>>()
            val redundant = HashSet<Int>()
            var freedom = 0
            for (piece in pieceOf.values.distinct()) {
                piece.solved.placements.forEach { (part, at) -> placements[PartId(part.value)] = at }
                piece.solved.motions.forEach { (part, ways) -> motions[PartId(part.value)] = ways }
                redundant += piece.redundant
                freedom += piece.solved.freedom
            }
            return Joined(placements, problems, freedom, motions, redundant)
                .also { it.pieces = JointPieces(document.joints, held, pieceOf) }
        }

        /**
         * The piece of [parts] placed, standing as [start] or [document] has them, its [relations] holding, [held] held
         * fast where it is among them; null where they clash.
         */
        private fun solved(
            document: Document,
            parts: Set<PartId>,
            relations: List<Pair<Int, Relation>>,
            held: PartId?,
            start: Map<PartId, Transform>? = null,
        ): Piece? {
            val assembly = Assembly(
                parts.associate { Placed(it.value) to (start?.get(it) ?: Joining.placementOf(document, it)) },
                listOfNotNull(held?.takeIf { it in parts }).map { Placed(it.value) }.toSet(),
                relations.map { it.second },
            )
            val solved = AssemblySolver(Joining.TOLERANCE).place(assembly) as? Placement.Solved ?: return null
            val redundant = relations.filter { it.second in solved.redundant }.map { it.first }.toSet()
            return Piece(parts, relations.map { it.first }.distinct(), solved, redundant)
        }
    }
}
