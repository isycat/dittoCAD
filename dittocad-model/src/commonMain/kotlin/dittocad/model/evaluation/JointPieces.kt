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
     * elsewhere, added or taken away: the pieces holding them solved again where the parts now stand, every other
     * placement, freedom and motion as [previous] has it. Null where a piece then clashes, or the document's joints are
     * not those placed, when every joint is placed again.
     */
    fun placedAgain(document: Document, made: Made, previous: Joined, moved: Set<PartId>): Joined? {
        if (document.joints !== joints && document.joints != joints) return null
        val again = moved.mapNotNull(pieceOf::get).distinct()
        val changes = HashMap<PartId, Transform?>()
        for (part in moved) changes[part] = Joining.placementOf(document, part).takeIf { part in document.partsById }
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
        ).also {
            it.pieces = JointPieces(document.joints, held, pieceOf.edited(pieces))
            it.partsPlaced = changes.size
        }
    }

    /**
     * The placing [previous] of a document carried on to [document], that document with the parts [gone] taken away and
     * with them their joints, the rest standing as they stood: each piece that held one of them parted into what its
     * other joints still relate and solved again, every other piece as [previous] placed it, its joints numbered by
     * their place among [document]'s. Where the part held fast for the others goes, or is left joined to none, the
     * first part joined after it is held instead, as placing them all holds it, and its piece solved again so. Null
     * where the joints left are not those or a piece then clashes, when every joint is placed again.
     */
    fun placedWithout(document: Document, made: Made, previous: Joined, gone: Set<PartId>): Joined? {
        val renumbered = renumberedIn(document, gone) ?: return null
        val holds = JointHolds(made)
        val relationsOf = { piece: Piece ->
            piece.joints.filter { renumbered[it] >= 0 }.flatMap { was ->
                val index = renumbered[was]
                val joint = document.joints[index]
                holds.relationsOf(index, joint, listOf(joint.a.part, joint.b.part).associateWith { Joining.placementOf(document, it) })
            }
        }
        val touched = gone.mapNotNull(pieceOf::get).distinct().toMutableList()
        val groups = touched.flatMap { piecesOf(relationsOf(it)) }.toMutableList()
        val holding = heldWithout(document, touched, groups)
        pieceOf[holding]?.takeIf { holding != held && it !in touched }?.let { piece ->
            touched += piece
            groups += piece.parts to relationsOf(piece)
        }
        val pieces = HashMap<PartId, Piece>()
        for ((parts, related) in groups) {
            val piece = solved(document, parts, related, holding) ?: return null
            piece.parts.forEach { pieces[it] = piece }
        }
        return carriedWithout(document, previous, Parting(gone, renumbered, holding), touched, pieces).takeIf { holds.problems.isEmpty() }
    }

    /** Each of this placing's joints numbered by its place among [document]'s, those of the parts [gone] -1; null where the rest are not [document]'s. */
    private fun renumberedIn(document: Document, gone: Set<PartId>): IntArray? {
        val renumbered = IntArray(joints.size) { -1 }
        var kept = 0
        for (index in joints.indices) {
            val joint = joints[index]
            if (joint.a.part in gone || joint.b.part in gone) continue
            if (kept >= document.joints.size || document.joints[kept] != joint) return null
            renumbered[index] = kept++
        }
        return renumbered.takeIf { kept == document.joints.size }
    }

    /**
     * The part held fast once the pieces [touched] are parted into [groups]: the one held, where it is still joined, else
     * the first part in [document] a joint still relates, found among the parts joined alone.
     */
    private fun heldWithout(document: Document, touched: List<Piece>, groups: List<Pair<Set<PartId>, List<Pair<Int, Relation>>>>): PartId? {
        val joined = groups.flatMapTo(HashSet()) { it.first }
        for ((part, piece) in pieceOf) if (piece !in touched) joined += part
        return held?.takeIf { it in joined } ?: joined.minByOrNull { document.partPlaces[it] ?: Int.MAX_VALUE }
    }

    /** The parts taken away, each joint's new number, -1 for theirs, and the part then held fast. */
    private class Parting(val gone: Set<PartId>, val renumbered: IntArray, val held: PartId?) {
        fun renumber(joints: Collection<Int>): Set<Int> = joints.filter { renumbered[it] >= 0 }.mapTo(HashSet()) { renumbered[it] }
    }

    /**
     * [previous] with the pieces [touched] replaced by [pieces], the parts [parting] takes out gone, and every joint
     * numbered as it says: the pieces left as they were renumbered alone, never solved again.
     */
    private fun carriedWithout(
        document: Document,
        previous: Joined,
        parting: Parting,
        touched: List<Piece>,
        pieces: Map<PartId, Piece>,
    ): Joined {
        val (gone, renumbered) = parting.gone to parting.renumbered
        val changes = HashMap<PartId, Transform?>()
        val motions = HashMap<PartId, List<Motion>?>()
        var freedom = previous.freedom
        for (was in touched) {
            freedom -= was.solved.freedom
            was.parts.forEach { part ->
                motions[part] = null
                if (part !in gone) changes[part] = Joining.placementOf(document, part)
            }
        }
        for (part in gone) changes[part] = null
        val solvedAgain = pieces.values.distinct()
        for (piece in solvedAgain) {
            changes += piece.solved.placements.mapKeys { PartId(it.key.value) }
            piece.solved.motions.forEach { (part, ways) -> motions[PartId(part.value)] = ways }
            freedom += piece.solved.freedom
        }
        // The pieces left as they were, their joints renumbered: as many as the jointed parts, none solved.
        val pieceOf = HashMap<PartId, Piece>()
        val renamed = HashMap<Piece, Piece>()
        for ((part, piece) in this.pieceOf) {
            if (part in gone || piece in touched) continue
            pieceOf[part] = renamed.getOrPut(piece) {
                Piece(piece.parts, piece.joints.map { renumbered[it] }, piece.solved, parting.renumber(piece.redundant))
            }
        }
        pieceOf += pieces
        val problems = previous.problems.entries.filter { renumbered[it.key] >= 0 }.associate { renumbered[it.key] to it.value }
        val redundant = parting.renumber(previous.redundant) - touched.flatMap { parting.renumber(it.redundant) }.toSet() +
            solvedAgain.flatMap { it.redundant }
        return Joined(previous.placements.edited(changes), problems, freedom, previous.motions.edited(motions), redundant)
            .also {
                it.pieces = JointPieces(document.joints, parting.held, pieceOf)
                it.partsPlaced = changes.size
            }
    }

    companion object {
        /** [relations] parted into pieces: the parts each relates to one another, with the relations among them. */
        private fun piecesOf(relations: List<Pair<Int, Relation>>): List<Pair<Set<PartId>, List<Pair<Int, Relation>>>> {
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
            return byRoot.map { (root, related) -> partsOf.getValue(root).toSet() to related }
        }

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
            val pieces = piecesOf(relations)
            val joined = pieces.flatMapTo(HashSet()) { it.first }
            val held = grounded.map { PartId(it.value) }.firstOrNull { it in joined }
            val pieceOf = HashMap<PartId, Piece>()
            for ((parts, related) in pieces) {
                val piece = solved(document, parts, related, held, start) ?: return null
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
