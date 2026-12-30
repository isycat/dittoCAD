package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * The rails faces to delete may close along, where they do not close to a point: a strip between two sides, as a
 * chamfer is, closes to the one edge its sides meet on, as a fillet does, its ends alone closing to points. Of faces
 * that run on into each other, a chamfer with the turns it takes round corners, the edges they share are ends, and
 * the edges either side of those are rails. A face alone with four edges closes along either pair across from each
 * other, the longer first; a ring, its two rims each a whole loop, along both.
 */
internal object Strips {
    fun railsOf(body: Body, taken: Set<Face>): List<Set<Edge>> {
        val choices = taken.map { face -> railsOf(face) { use -> body.facesOn(use.edge).all { it in taken } } }
        val first = choices.map { it.firstOrNull().orEmpty() }
        val second = choices.singleOrNull { it.size == 2 }?.let { alone ->
            choices.map { if (it === alone) it.last() else it.firstOrNull().orEmpty() }
        }
        return listOfNotNull(first, second).map { rails -> rails.flatten().toSet() }.filter { it.isNotEmpty() }
    }

    /** The pairs of rails [face] may close along, likeliest first: [shared] says which of its edges another face to delete shares. */
    private fun railsOf(face: Face, shared: (Coedge) -> Boolean): List<List<Edge>> {
        // A ring round a shaft's end, as a chamfer of its whole rim is, has no ends: its two rims are its rails.
        val rims = face.loops.takeIf { it.size == 2 }?.mapNotNull { loop -> loop.coedges.singleOrNull()?.takeIf { !shared(it) }?.edge }
        if (rims?.size == 2) return listOf(rims)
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
     * has four edges too, or more where a later face cut across one side, and one side on a face [face] has a side on,
     * as a chamfer's turn round a corner has, and on across that face's other end. [face] alone where it is no strip or runs on into nothing.
     */
    fun chainOf(body: Body, face: Face): Set<Face> {
        val rails = railsOf(face) { false }.firstOrNull() ?: return setOf(face)
        // A ring has no ends to run on across.
        val ends = (face.loops.singleOrNull() ?: return setOf(face)).coedges.map { it.edge }.filterNot { it in rails }
        val chain = LinkedHashSet<Face>()
        chain.add(face)
        for (end in ends) followOnward(body, face, end, chain)
        return chain
    }

    /** Appends the strip's faces from [start] on across its end [firstAcross], as far as they run, into [chain]. */
    private fun followOnward(body: Body, start: Face, firstAcross: Edge, chain: MutableSet<Face>) {
        var step = nextStep(body, start, firstAcross, chain)
        while (step != null) {
            chain.add(step.first)
            step = nextStep(body, step.first, step.second, chain)
        }
    }

    private fun nextStep(body: Body, from: Face, across: Edge, chain: Set<Face>): Pair<Face, Edge>? {
        val next = body.facesOn(across).firstOrNull { it !== from }?.takeIf { it !in chain } ?: return null
        // A chamfer piece a later face cut across one side has more edges than four.
        val uses = next.loops.singleOrNull()?.coedges
            ?.takeIf { it.size == SIDES || (it.size > SIDES && next.surface.chamfers) } ?: return null
        val at = uses.indexOfFirst { it.edge === across }
        val round = List(uses.size) { i -> uses[(at + i) % uses.size].edge }
        val fromSides = sidesOf(body, from, across)
        val shared = body.facesOn(round[1]).any { it !== next && it in fromSides } ||
            body.facesOn(round.last()).any { it !== next && it in fromSides }
        return if (shared) farEnd(body, next, round)?.let { next to it } else null
    }

    private fun sidesOf(body: Body, face: Face, except: Edge): Set<Face> {
        val found = LinkedHashSet<Face>()
        for (edge in face.edges) {
            if (edge === except) continue
            for (owner in body.facesOn(edge)) {
                if (owner !== face) found.add(owner)
            }
        }
        return found
    }

    /**
     * The end of [next], its edges [round] from the one it was come to across, it runs on across: the one across from
     * that, or of more, as a piece a later face cut across one side has, the one it meets the next piece along
     * smoothly, as a chamfer's pieces round a rounded corner meet.
     */
    private fun farEnd(body: Body, next: Face, round: List<Edge>): Edge? = round.drop(2).dropLast(1).let { middle ->
        middle.singleOrNull() ?: middle.singleOrNull { edge ->
            body.facesOn(edge).any { it !== next && it.surface.chamfers && RoundReading.smooth(next, it, edge) }
        }
    }

    /** Whether a chamfer's piece lies on this surface: a flat one along a straight edge, a cone round a rounded corner. */
    private val Surface.chamfers: Boolean get() = this is Plane || this is Cone

    /** How long [edge] is, near enough to tell a strip's sides from its ends. */
    private fun lengthOf(edge: Edge): Double = (edge.end - edge.start) * edge.curve.derivative((edge.start + edge.end) / 2).length

    /** The edges of a face that is a strip on its own: two sides and two ends. */
    private const val SIDES = 4
}
