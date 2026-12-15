package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.reachable

/**
 * How the faces of [body] stand beside one another, for finding what a face is part of: two faces share an edge, and the
 * edge may be on the rim of an opening in one of them, the mouth of a hole or the foot of a boss, which that face is
 * whole without. A hole's wall is part of the hole and not of the face it opens in.
 */
internal class Neighbours(private val body: Body) {
    /** The edges on the rim of an opening in each face that has one. */
    private val rims: Map<Face, Set<Edge>> = body.faces.filter { it.loops.size > 1 }.associateWith { face ->
        face.loops.filter { BodyCheck.hole(face, it) }.flatMapTo(LinkedHashSet()) { loop -> loop.coedges.map { it.edge } }
    }

    private val users: Map<Edge, List<Face>> =
        body.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })

    private fun opensAt(face: Face, edge: Edge): Boolean = rims[face]?.contains(edge) == true

    /** The faces [face] stands together with: those it shares an edge with that is on the rim of no opening in either. */
    private fun joined(face: Face): List<Face> =
        face.edges.filterNot { opensAt(face, it) }.flatMap { edge -> users.getValue(edge).filterNot { opensAt(it, edge) } }

    /** [taken] and each face sharing an edge with them, but a face that only opens there: what stands on them, never what they stand on. */
    fun grown(taken: Set<Face>): Set<Face> =
        taken + taken.flatMap { face -> face.edges.flatMap { edge -> users.getValue(edge).filterNot { opensAt(it, edge) } } }

    /**
     * [taken] and what taking them cuts off: of the faces that stood together with them, no opening's rim between, each
     * group left joined to no larger one. A boss's cap goes with its wall, and the far end of a slot with its middle.
     */
    fun withCutOff(taken: Set<Face>): Set<Face> {
        val stood = taken.flatMapTo(LinkedHashSet()) { reachable(it, ::joined) } - taken
        val groups = generateSequence(stood to emptyList<List<Face>>()) { (left, groups) ->
            left.firstOrNull()?.let { seed -> reachable(seed) { face -> joined(face).filter { it in left } } }
                ?.let { group -> left - group.toSet() to groups + listOf(group) }
        }.last().second
        val largest = groups.maxOfOrNull { it.size } ?: return taken
        return taken + groups.filter { it.size < largest }.flatten()
    }
}
