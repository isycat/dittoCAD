package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * The rails faces to delete may close along, where they do not close to a point: a strip between two sides, as a
 * chamfer is, closes to the one edge its sides meet on, as a fillet does, its ends alone closing to points. Of faces
 * that run on into each other, a chamfer with the turns it takes round corners, the edges they share are ends, and
 * the edges either side of those are rails. A face alone with four edges closes along either pair across from each
 * other, the longer first.
 */
internal object Strips {
    fun railsOf(body: Body, taken: Set<Face>): List<Set<Edge>> {
        val beside = body.facesOf
        val choices = taken.map { face -> railsOf(face) { use -> beside.getValue(use.edge).all { it in taken } } }
        val first = choices.map { it.firstOrNull().orEmpty() }
        val second = choices.singleOrNull { it.size == 2 }?.let { alone ->
            choices.map { if (it === alone) it.last() else it.firstOrNull().orEmpty() }
        }
        return listOfNotNull(first, second).map { rails -> rails.flatten().toSet() }.filter { it.isNotEmpty() }
    }

    /** The pairs of rails [face] may close along, likeliest first: [shared] says which of its edges another face to delete shares. */
    private fun railsOf(face: Face, shared: (Coedge) -> Boolean): List<List<Edge>> {
        val uses = face.loops.singleOrNull()?.coedges ?: return emptyList()
        val beside = { at: Int -> shared(uses[(at + 1) % uses.size]) || shared(uses[(at + uses.size - 1) % uses.size]) }
        val along = uses.indices.filter { !shared(uses[it]) && beside(it) }.map { uses[it].edge }
        return when {
            uses.any(shared) -> listOfNotNull(along.takeIf { it.size == 2 })
            uses.size == SIDES ->
                uses.map { it.edge }.withIndex().partition { it.index % 2 == 0 }.toList()
                    .map { across -> across.map { it.value } }.sortedByDescending { it.sumOf(::lengthOf) }
            else -> emptyList()
        }
    }

    /**
     * [face] with the faces it runs on into as one strip, where it is one: across each of its ends the face there that
     * has four edges too and one side on a face [face] has a side on, as a chamfer's turn round a corner has, and on
     * across that face's other end. [face] alone where it is no strip or runs on into nothing.
     */
    fun chainOf(body: Body, face: Face): Set<Face> {
        val rails = railsOf(face) { false }.firstOrNull() ?: return setOf(face)
        val ends = face.loops.single().coedges.map { it.edge }.filterNot { it in rails }
        return ends.fold(setOf(face)) { chain, end -> onward(body, face, end, chain) }
    }

    /** [chain] with the strip's faces from [from] on across its end [across], as far as they run. */
    private tailrec fun onward(body: Body, from: Face, across: Edge, chain: Set<Face>): Set<Face> {
        val beside = body.facesOf
        val sidesOf = { face: Face, end: Edge -> face.edges.filterNot { it === end }.flatMap(beside::getValue).filterNot { it === face } }
        val next = beside.getValue(across).firstOrNull { it !== from }?.takeIf { it !in chain } ?: return chain
        val uses = next.loops.singleOrNull()?.coedges?.takeIf { it.size == SIDES } ?: return chain
        val round = uses.indexOfFirst { it.edge === across }.let { at -> (uses.drop(at) + uses.take(at)).map { it.edge } }
        val (rails, far) = listOf(round[1], round.last()) to round[2]
        val shared = rails.flatMap(beside::getValue).any { it !== next && it in sidesOf(from, across) }
        return if (shared) onward(body, next, far, chain + next) else chain
    }

    /** How long [edge] is, near enough to tell a strip's sides from its ends. */
    private fun lengthOf(edge: Edge): Double = (edge.end - edge.start) * edge.curve.derivative((edge.start + edge.end) / 2).length

    /** The edges of a face that is a strip on its own: two sides and two ends. */
    private const val SIDES = 4
}
