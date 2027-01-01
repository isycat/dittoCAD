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
import dittocad.model.document.before
import dittocad.model.document.holds
import dittocad.model.document.numberOf
import dittocad.model.document.with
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
    // The joints taken away since the pieces were first numbered, by their places then, in order: each piece keeps its
    // joints numbered so, and one after a joint taken away is one sooner among [joints], so a joint taken away renumbers
    // no piece it was not in.
    private val gone: IntArray = IntArray(0),
) {
    val reached: Set<PartId> get() = pieceOf.keys

    /** A piece placed: its parts, its joints by their numbers, how it was solved, and the joints it found redundant. */
    private class Piece(val parts: Set<PartId>, val joints: List<Int>, val solved: Placement.Solved, val redundant: Set<Int>)

    // A piece's joint's place among [joints], and the number a joint there keeps in a piece.
    private fun placeOf(number: Int): Int = number - gone.before(number)

    private fun numberOf(place: Int): Int = gone.numberOf(place)

    // [piece], solved where its joints are numbered by their places among [joints], numbered as the pieces are.
    private fun numbered(piece: Piece, by: (Int) -> Int): Piece =
        if (gone.isEmpty()) piece else Piece(piece.parts, piece.joints.map(by), piece.solved, piece.redundant.mapTo(LinkedHashSet(), by))

    /**
     * The placing [previous] of a document carried on to [document], that document with only the parts [moved] placed
     * elsewhere, added or taken away: the pieces holding them solved again where the parts now stand, every other
     * placement, freedom and motion as [previous] has it. Null where a piece then collisions, or the document's joints are
     * not those placed, when every joint is placed again.
     */
    fun placedAgain(document: Document, made: Made, previous: Joined, moved: Set<PartId>): Joined? {
        if (document.joints !== joints && document.joints != joints) return null
        if (moved.any { it !in document.partsById && it in pieceOf }) return null
        val again = moved.mapNotNull(pieceOf::get).distinct()
        val changes = LinkedHashMap<PartId, Transform?>()
        for (part in moved) changes[part] = Joining.placementOf(document, part).takeIf { part in document.partsById }
        val pieces = LinkedHashMap<PartId, Piece>()
        var freedom = previous.freedom
        val motions = LinkedHashMap<PartId, List<Motion>?>()
        val redundant = LinkedHashSet(previous.redundant)
        for (was in again) {
            val relations = JointHolds(made).let { holds ->
                was.joints.map(::placeOf).flatMap { index ->
                    val joint = joints[index]
                    holds.relationsOf(index, joint, listOf(joint.a.part, joint.b.part).associateWith { Joining.placementOf(document, it) })
                }
            }
            val solved = solved(document, was.parts, relations, held) ?: return null
            val piece = numbered(solved, ::numberOf)
            piece.parts.forEach { pieces[it] = piece }
            changes += piece.solved.placements.mapKeys { PartId(it.key.value) }
            freedom += piece.solved.freedom - was.solved.freedom
            was.parts.forEach { motions[it] = null }
            piece.solved.motions.forEach { (part, ways) -> motions[PartId(part.value)] = ways }
            redundant -= was.redundant.map(::placeOf).toSet()
            redundant += solved.redundant
        }
        return Joined(
            previous.placements.edited(changes),
            previous.problems,
            freedom,
            previous.motions.edited(motions),
            redundant,
        ).also {
            it.pieces = JointPieces(document.joints, held, pieceOf.edited(pieces), gone)
            it.partsPlaced = changes.size
        }
    }

    /**
     * The placing [previous] of a document carried on to [document], that document with the parts [gone] taken away and
     * with them their joints, the rest standing as they stood: each piece that held one of them parted into what its
     * other joints still relate and solved again, every other piece as [previous] placed it, never renumbered. Where the
     * part held fast for the others goes, or is left joined to none, the first part joined after it is held instead, as
     * placing them all holds it, and its piece solved again so. Null where the joints left are not those or a piece then
     * collisions, when every joint is placed again.
     */
    fun placedWithout(document: Document, made: Made, previous: Joined, gone: Set<PartId>): Joined? {
        val taken = takenIn(document, gone) ?: return null
        val after = JointPieces(document.joints, held, pieceOf, taken.fold(this.gone) { all, at -> all.with(numberOf(at)) })
        val holds = JointHolds(made)
        val relationsOf = { piece: Piece ->
            piece.joints.map(after::placeOf).flatMap { index ->
                val joint = document.joints[index]
                holds.relationsOf(index, joint, listOf(joint.a.part, joint.b.part).associateWith { Joining.placementOf(document, it) })
            }
        }
        val touched = gone.mapNotNull(pieceOf::get).distinct().toMutableList()
        val groups = touched.flatMap { piece -> piecesOf(document, relationsOf(after.kept(piece))) }.toMutableList()
        val holding = heldWithout(document, touched, groups)
        pieceOf[holding]?.takeIf { holding != held && it !in touched }?.let { piece ->
            touched += piece
            groups += piece.parts to relationsOf(piece)
        }
        val pieces = LinkedHashMap<PartId, Piece>()
        for ((parts, related) in groups) {
            val piece = solved(document, parts, related, holding) ?: return null
            piece.parts.forEach { pieces[it] = piece }
        }
        val wasRedundant = touched.flatMapTo(LinkedHashSet()) { piece -> piece.redundant.filterNot { it in this.gone }.map(::placeOf) }
        val parting = Parting(gone, taken, holding, wasRedundant, if (toldIn(document, gone) == null) joints.size else 0)
        return after.carriedWithout(document, previous, parting, touched, pieces).takeIf { holds.problems.isEmpty() }
    }

    // [piece] with only the joints left among [joints].
    private fun kept(piece: Piece): Piece = Piece(piece.parts, piece.joints.filterNot { it in gone }, piece.solved, piece.redundant)

    /**
     * The places among this placing's joints of those [document] took away with the parts [gone], in order: as it took
     * them, where it says so ([Document.jointsTaken]); else found by going through the joints. Null where the joints
     * left are not [document]'s.
     */
    private fun takenIn(document: Document, gone: Set<PartId>): IntArray? {
        toldIn(document, gone)?.let { return it }
        val taken = ArrayList<Int>()
        var kept = 0
        for (index in joints.indices) {
            val joint = joints[index]
            if (joint.a.part in gone || joint.b.part in gone) {
                taken += index
                continue
            }
            if (kept >= document.joints.size || document.joints[kept] != joint) return null
            kept++
        }
        return taken.toIntArray().takeIf { kept == document.joints.size }
    }

    // The places of the joints [document] says it took away with the parts [gone] ([Document.jointsTaken]), if it does.
    private fun toldIn(document: Document, gone: Set<PartId>): IntArray? =
        document.jointsTaken?.takeIf { it.from === joints && it.left === document.joints && it.parts == gone }?.at

    /**
     * The part held fast once the pieces [touched] are parted into [groups]: the one held, where it is still joined, else
     * the first part in [document] a joint still relates, found among the parts joined alone.
     */
    private fun heldWithout(document: Document, touched: List<Piece>, groups: List<Pair<Set<PartId>, List<Pair<Int, Relation>>>>): PartId? {
        val holding = held ?: return null
        if (pieceOf[holding]?.let { it !in touched } == true || groups.any { holding in it.first }) return holding
        val joined = groups.flatMapTo(LinkedHashSet()) { it.first }
        for ((part, piece) in pieceOf) if (piece !in touched) joined += part
        return joined.minByOrNull { document.partPlaces[it] ?: Int.MAX_VALUE }
    }

    /**
     * The parts taken away, the places of the joints taken with them among the joints before, in order, the part then
     * held fast, and the joints the pieces solved again had found redundant, by their places before.
     */
    private class Parting(val gone: Set<PartId>, val taken: IntArray, val held: PartId?, val wasRedundant: Set<Int>, val goneOver: Int) {
        // Where the joint at [place] before stands now; null where it was taken away.
        fun now(place: Int): Int? = if (taken.holds(place)) null else place - taken.before(place)

        fun renumber(joints: Collection<Int>): Set<Int> = joints.mapNotNullTo(LinkedHashSet(), ::now)
    }

    /**
     * [previous] with the pieces [touched] replaced by [pieces], solved where the joints are numbered by their places
     * among [document]'s, the parts [parting] takes out gone: the pieces left as they were, never renumbered, and only
     * the joints the placing says are redundant or cannot hold renumbered.
     */
    private fun carriedWithout(
        document: Document,
        previous: Joined,
        parting: Parting,
        touched: List<Piece>,
        pieces: Map<PartId, Piece>,
    ): Joined {
        val gone = parting.gone
        val changes = LinkedHashMap<PartId, Transform?>()
        val motions = LinkedHashMap<PartId, List<Motion>?>()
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
        val numbered = solvedAgain.associateWith { numbered(it, ::numberOf) }
        val edits = LinkedHashMap<PartId, Piece?>()
        for (piece in touched) piece.parts.forEach { edits[it] = null }
        for ((part, piece) in pieces) edits[part] = numbered.getValue(piece)
        val problems = previous.problems.entries.mapNotNull { (at, problem) -> parting.now(at)?.let { it to problem } }.toMap()
        val redundant = parting.renumber(previous.redundant.filterNot { it in parting.wasRedundant }) + solvedAgain.flatMap { it.redundant }
        return Joined(previous.placements.edited(changes), problems, freedom, previous.motions.edited(motions), redundant)
            .also {
                it.pieces = JointPieces(document.joints, parting.held, pieceOf.edited(edits), this.gone)
                it.partsPlaced = changes.size
                it.jointsGoneOver = parting.goneOver + previous.problems.size + previous.redundant.size +
                    touched.sumOf { piece -> piece.joints.size }
            }
    }

    companion object {
        /** [relations] parted into pieces: the parts each relates to one another, with the relations among them. */
        private fun piecesOf(
            document: Document,
            relations: List<Pair<Int, Relation>>,
        ): List<Pair<Set<PartId>, List<Pair<Int, Relation>>>> {
            val sets = LinkedHashMap<PartId, PartId>()
            fun of(part: PartId): PartId {
                var at = part
                while (sets.getOrPut(at) { at } != at) at = sets.getValue(at)
                return at
            }
            for ((_, relation) in relations) {
                val ends = relation.references.map { PartId(it.part.value) }
                ends.drop(1).forEach { sets[of(it)] = of(ends.first()) }
            }
            val boards = BoardHolds(document)
            for (part in sets.keys.toList()) {
                boards.reached(part).forEach { sets[of(it)] = of(part) }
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
         * their place among them, the first part they reach held, [problems] those its joints were made with: piece by piece,
         * kept so. Null where a piece collisions, when the whole is placed at once to say which joints collision.
         */
        fun placed(
            document: Document,
            start: Map<PartId, Transform>,
            relations: List<Pair<Int, Relation>>,
            problems: Map<Int, Problem>,
        ): Joined? {
            val pieces = piecesOf(document, relations)
            val held = pieces.asSequence().flatMap { it.first }.minByOrNull { document.partPlaces.getValue(it) }
            val pieceOf = LinkedHashMap<PartId, Piece>()
            for ((parts, related) in pieces) {
                val piece = solved(document, parts, related, held, start) ?: return null
                piece.parts.forEach { pieceOf[it] = piece }
            }
            val placements = LinkedHashMap<PartId, Transform>()
            val motions = LinkedHashMap<PartId, List<Motion>>()
            val redundant = LinkedHashSet<Int>()
            var freedom = 0
            for (piece in pieceOf.values.distinct()) {
                piece.solved.placements.forEach { (part, at) -> placements[PartId(part.value)] = at }
                piece.solved.motions.forEach { (part, ways) -> motions[PartId(part.value)] = ways }
                redundant += piece.redundant
                freedom += piece.solved.freedom
            }
            return Joined(JointPlaces(document, placements), problems, freedom, motions, redundant).also {
                it.pieces = JointPieces(document.joints, held, pieceOf)
                it.partsPlaced = placements.size
            }
        }

        /**
         * The piece of [parts] placed, standing as [start] or [document] has them, its [relations] holding, [held] held
         * fast where it is among them; null where they collide.
         */
        private fun solved(
            document: Document,
            parts: Set<PartId>,
            relations: List<Pair<Int, Relation>>,
            held: PartId?,
            start: Map<PartId, Transform>? = null,
        ): Piece? {
            val rigid = document.boardRelations(parts)
            if (rigid.any { fixed -> fixed.references.any { PartId(it.part.value) !in parts } }) return null
            val assembly = Assembly(
                parts.associate { Placed(it.value) to (start?.get(it) ?: Joining.placementOf(document, it)) },
                listOfNotNull(held?.takeIf { it in parts }).map { Placed(it.value) }.toSet(),
                rigid + relations.map { it.second },
            )
            val solved = AssemblySolver(Joining.TOLERANCE).place(assembly) as? Placement.Solved ?: return null
            val redundant = relations.filter { it.second in solved.redundant }.map { it.first }.toSet()
            return Piece(parts, relations.map { it.first }.distinct(), solved, redundant)
        }
    }
}
