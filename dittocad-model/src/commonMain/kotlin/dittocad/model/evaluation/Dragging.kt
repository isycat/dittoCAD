package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.Placement
import dittocad.constraints.Relation
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.Joint
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.constraints.PartId as Placed

/**
 * A drag of [part], kept from its first step to its last. While it goes every other part stands fast, so the parts its
 * joints do not reach, however many joints away, place nothing it does: a step relates only the joints of the part's
 * piece, the parts its joints reach, reads only their faces, and solves only them, as solving every joint would place
 * them. Of the joints elsewhere only whether they hold is asked, once, as the drag begins: where some cannot, the drag
 * cannot be taken, as solving them all says. Pattern copies, placed from their sources, may move with the drag, so the
 * pieces holding one are asked again each step.
 *
 * Scales, per step, with the piece's parts and joints and the pieces holding pattern copies; as it begins, with the
 * pieces placed otherwise or made anew since the last drag began ([HeldPieces]), or once with every joint where nothing
 * was kept.
 */
class Dragging(
    start: Document,
    bodiesOf: (PartId) -> Collection<Volume>,
    private val parameters: Map<String, Quantity>,
    val part: PartId,
    originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    // What the parts are made as, an edit of the map [before] was found from, and whether each piece of the joints held
    // as the last drag began: only the pieces changed since are asked again ([HeldPieces]).
    private val madeFrom: Map<PartId, *>? = null,
    private val before: HeldPieces? = null,
) {
    private val made = Made(bodiesOf, originOf, parameters)

    private var joints: List<Joint> = start.joints

    /** Each part's joints, by their place among the document's: made once for the drag, as its joints do not change. */
    private var jointsOf: Map<PartId, List<Int>> = start.jointsByPart

    /** The parts patterns place from their sources: they move as their sources do. */
    private val copies: Set<PartId> = start.patternOfCopy.keys

    /** The pieces not the part's whose joints cannot hold as they stand, and those holding a pattern copy, asked again each step. */
    private val outside: Outside by lazy {
        held.let { Outside(it.blocked.map(HeldPieces.Piece::parts), it.copied.map(HeldPieces.Piece::parts)) }
    }

    private val heldMade = lazy { HeldPieces.of(start, parameters, madeFrom, before) { pieceHeld(start, it) } }
    private val held: HeldPieces by heldMade

    /** Whether each piece of the joints holds as the drag began, where a step has asked: what the next drag starts from. */
    val heldPieces: HeldPieces? get() = if (heldMade.isInitialized()) held else null

    /** Whether a joint of the document holds [face] already, looked up by its part's joints: snapping joins no two of them again. */
    fun joined(face: PartFace): Boolean = jointsOf[face.part].orEmpty().any { joints[it].a == face || joints[it].b == face }

    /** Every part a step has placed: any of them may now stand elsewhere than where the drag began, with the pattern copies. */
    val placedSoFar: Set<PartId> get() = placed + copies

    private val placed = LinkedHashSet<PartId>()

    /** How many joints were related, all told: what the drag's steps cost, for tests. */
    var jointsRelated: Long = 0
        private set

    /**
     * Where [pull]'s part, [part], and the parts its joints reach go as it is dragged in [document], placed as the drag
     * has left it, with [tried], a joint snapping would add, held too: as [Joining.dragged] says. Every part not given
     * stays where it is.
     */
    fun step(document: Document, pull: Pull, tried: Joint? = null): Map<PartId, Transform>? {
        require(pull.part == part) { "a drag of $part pulled by ${pull.part}" }
        if (document.joints !== joints) {
            joints = document.joints
            jointsOf = document.jointsByPart
        }
        val piece = pieceOf(document, part, tried)
        val moving = document.movingWith(part)
        val relations = piece.relations
        val placements = when {
            relations.none { relation -> relation.references.any { PartId(it.part.value) in moving } } -> {
                val at = Joining.placementOf(document, part)
                val shift = Transform.translation(pull.target - at.point(pull.grabbed))
                moving.associateWith { shift after Joining.placementOf(document, it) }
            }
            outside.blocks(document, piece.parts) -> null
            else -> solved(document, piece, moving, pull)
        }
        placements?.let { placed += it.keys }
        return placements
    }

    /** [piece] placed as [pull] drags [part], every other part of it held, its [relations] holding; null where they cannot. */
    private fun solved(document: Document, piece: Piece, moving: Set<PartId>, pull: Pull): Map<PartId, Transform>? {
        val stops = piece.stops()
        val assembly = Assembly(
            piece.parts.associate { Placed(it.value) to Joining.placementOf(document, it) },
            piece.parts.filter { it !in moving }.map { Placed(it.value) }.toSet(),
            piece.boards.relations() + piece.relations,
            stops.turns,
            stops.slides,
        )
        val placement = AssemblySolver(Joining.TOLERANCE).drag(assembly, Placed(part.value), pull.grabbed, pull.target)
        return (placement as? Placement.Solved)?.placements?.mapKeys { PartId(it.key.value) }
    }

    /** The joints a piece holds, by their place among the document's, each with what it relates and the stops it sets. */
    private class Piece(val parts: Set<PartId>, val held: List<Held>, val boards: BoardHolds) {
        val relations = held.flatMap { it.relations }

        fun stops(): Stops = Stops().also { stops ->
            held.forEach {
                stops.turns += it.stops.turns
                stops.slides += it.stops.slides
            }
        }
    }

    /** What the [index]-th joint holds: its relations and stops, made as its parts stand. */
    private class Held(val index: Int, val relations: List<Relation>, val stops: Stops) {
        /** The parts it holds to each other: none for a joint that cannot be made. */
        val parts: List<Placed> get() = relations.flatMap { relation -> relation.references.map { it.part } } +
            stops.turns.flatMap { listOf(it.a.part, it.b.part) } + stops.slides.flatMap { listOf(it.a.part, it.b.part) }
    }

    /**
     * The piece of [document] holding [from]: the parts its joints, with [tried], reach, joint by joint, and those joints
     * in the document's order, [tried] last, as solving them all orders them.
     */
    private fun pieceOf(document: Document, from: PartId, tried: Joint?): Piece {
        val parts = linkedSetOf(from)
        val seen = LinkedHashSet<Int>()
        val held = ArrayList<Held>()
        val boards = BoardHolds(document)
        val waiting = ArrayDeque(listOf(from))
        while (waiting.isNotEmpty()) {
            val next = waiting.removeFirst()
            boards.reached(next).filter { parts.add(it) }.forEach(waiting::addLast)
            val own = jointsOf[next].orEmpty() + listOfNotNull(joints.size.takeIf { tried != null && next in tried.parts })
            for (index in own) {
                if (!seen.add(index)) continue
                val joint = if (index == joints.size) checkNotNull(tried) else joints[index]
                val holding = heldOf(document, index, joint)
                held += holding
                holding.parts.map { PartId(it.value) }.filter { parts.add(it) }.forEach(waiting::addLast)
            }
        }
        return Piece(parts, held.sortedBy { it.index }, boards)
    }

    private fun heldOf(document: Document, index: Int, joint: Joint): Held {
        jointsRelated++
        if (joint.a.part !in document.partsById || joint.b.part !in document.partsById) return Held(index, emptyList(), Stops())
        val placements = joint.parts.associateWith { Joining.placementOf(document, it) }
        val stops = Stops()
        val holds = JointHolds(made)
        holds.stopsOf(index, joint, placements, stops)
        return Held(index, holds.relationsOf(index, joint, placements).map { it.second }, stops)
    }

    /** The piece of [document] holding [from], whether it holds where its parts stand and whether it holds a pattern copy. */
    private fun pieceHeld(document: Document, from: PartId): HeldPieces.Piece {
        val piece = pieceOf(document, from, null)
        val copied = piece.parts.any { it in copies }
        return HeldPieces.Piece(piece.parts, copied || holds(document, piece), copied)
    }

    /** Whether [piece]'s joints hold, its parts standing where [document] places them, as solving them with the rest says. */
    private fun holds(document: Document, piece: Piece): Boolean {
        val relations = piece.relations
        if (relations.isEmpty()) return true
        val stops = piece.stops()
        val parts = piece.parts.map { Placed(it.value) }
        val assembly = Assembly(
            parts.associateWith { Joining.placementOf(document, PartId(it.value)) },
            parts.toSet(),
            relations,
            stops.turns,
            stops.slides,
        )
        return AssemblySolver(Joining.TOLERANCE).place(assembly) is Placement.Solved
    }

    /** The pieces apart from the part's that stop its drag: [blocked] always, those [copied] as they stand at each step. */
    private inner class Outside(val blocked: List<Set<PartId>>, val copied: List<Set<PartId>>) {
        /** Whether a piece apart from the part's, now [mine], cannot hold, which stops the drag. */
        fun blocks(document: Document, mine: Set<PartId>): Boolean = blocked.any { piece -> piece.none { it in mine } } ||
            copied.any { piece -> piece.none { it in mine } && !holds(document, pieceOf(document, piece.first(), null)) }
    }
}

/** The parts a joint's two ends are on. */
private val Joint.parts: List<PartId> get() = listOf(a.part, b.part).distinct()
