package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.Placement
import dittocad.constraints.Relation
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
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
 * Scales, per step, with the piece's parts and joints and the pieces holding pattern copies; as it begins, once, with the
 * document's joints and pattern copies.
 */
class Dragging(
    start: Document,
    bodiesOf: (PartId) -> Collection<Body>,
    parameters: Map<String, Quantity>,
    val part: PartId,
    originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
) {
    private val made = Made(bodiesOf, originOf, parameters)

    private var joints: List<Joint> = start.joints

    /** Each part's joints, by their place among the document's: made once for the drag, as its joints do not change. */
    private var jointsOf: Map<PartId, List<Int>> = jointsByPart(joints)

    /** The parts patterns place from their sources: they move as their sources do. */
    private val copies: Set<PartId> = start.patterns.flatMapTo(HashSet()) { pattern -> pattern.copies.map { it.part } }

    /** The pieces not the part's whose joints cannot hold as they stand, and those holding a pattern copy, asked again each step. */
    private val outside: Outside by lazy { outsideOf(start) }

    /** The faces the document's joints hold already: snapping joins no two of them again. */
    val joinedFaces: Set<PartFace> by lazy { joints.flatMapTo(HashSet()) { listOf(it.a, it.b) } }

    /** Every part a step has placed: any of them may now stand elsewhere than where the drag began, with the pattern copies. */
    val placedSoFar: Set<PartId> get() = placed + copies

    private val placed = HashSet<PartId>()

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
            jointsOf = jointsByPart(joints)
        }
        val piece = pieceOf(document, part, tried)
        val relations = piece.relations()
        val placements = when {
            relations.none { relation -> relation.references.any { it.part.value == part.value } } -> {
                val at = Joining.placementOf(document, part)
                mapOf(part to (Transform.translation(pull.target - at.point(pull.grabbed)) after at))
            }
            outside.blocks(document, piece.parts) -> null
            else -> solved(document, piece, relations, pull)
        }
        placements?.let { placed += it.keys }
        return placements
    }

    /** [piece] placed as [pull] drags [part], every other part of it held, its [relations] holding; null where they cannot. */
    private fun solved(document: Document, piece: Piece, relations: List<Relation>, pull: Pull): Map<PartId, Transform>? {
        val stops = piece.stops()
        val assembly = Assembly(
            piece.parts.associate { Placed(it.value) to Joining.placementOf(document, it) },
            piece.parts.filter { it != part }.map { Placed(it.value) }.toSet(),
            relations,
            stops.turns,
            stops.slides,
        )
        val placement = AssemblySolver(Joining.TOLERANCE).drag(assembly, Placed(part.value), pull.grabbed, pull.target)
        return (placement as? Placement.Solved)?.placements?.mapKeys { PartId(it.key.value) }
    }

    /** The joints a piece holds, by their place among the document's, each with what it relates and the stops it sets. */
    private class Piece(val parts: Set<PartId>, val held: List<Held>) {
        fun relations(): List<Relation> = held.flatMap { it.relations }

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
        val seen = HashSet<Int>()
        val held = ArrayList<Held>()
        val waiting = ArrayDeque(listOf(from))
        while (waiting.isNotEmpty()) {
            val next = waiting.removeFirst()
            val own = jointsOf[next].orEmpty() + listOfNotNull(joints.size.takeIf { tried != null && next in tried.parts })
            for (index in own) {
                if (!seen.add(index)) continue
                val joint = if (index == joints.size) checkNotNull(tried) else joints[index]
                val holding = heldOf(document, index, joint)
                held += holding
                holding.parts.map { PartId(it.value) }.filter { parts.add(it) }.forEach(waiting::addLast)
            }
        }
        return Piece(parts, held.sortedBy { it.index })
    }

    private fun heldOf(document: Document, index: Int, joint: Joint): Held {
        jointsRelated++
        val placements = joint.parts.associateWith { Joining.placementOf(document, it) }
        val stops = Stops()
        val holds = JointHolds(made)
        holds.stopsOf(index, joint, placements, stops)
        return Held(index, holds.relationsOf(index, joint, placements).map { it.second }, stops)
    }

    /**
     * The pieces of [document] other than [part]'s: those whose joints cannot hold where their parts stand, and those
     * holding a pattern copy, which may move with the drag.
     */
    private fun outsideOf(document: Document): Outside {
        val mine = pieceOf(document, part, null).parts
        val done = HashSet(mine)
        val blocked = ArrayList<Set<PartId>>()
        val copied = ArrayList<Set<PartId>>()
        for (joint in joints) {
            for (end in joint.parts) {
                if (end in done) continue
                val piece = pieceOf(document, end, null)
                done += piece.parts
                when {
                    piece.parts.any { it in copies } -> copied += piece.parts
                    !holds(document, piece) -> blocked += piece.parts
                }
            }
        }
        return Outside(blocked, copied)
    }

    /** Whether [piece]'s joints hold, its parts standing where [document] places them, as solving them with the rest says. */
    private fun holds(document: Document, piece: Piece): Boolean {
        val relations = piece.relations()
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

    private companion object {
        fun jointsByPart(joints: List<Joint>): Map<PartId, List<Int>> {
            val of = HashMap<PartId, MutableList<Int>>()
            joints.forEachIndexed { index, joint -> joint.parts.forEach { of.getOrPut(it, ::ArrayList) += index } }
            return of
        }
    }
}

/** The parts a joint's two ends are on. */
private val Joint.parts: List<PartId> get() = listOf(a.part, b.part).distinct()
