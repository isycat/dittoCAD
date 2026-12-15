package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * [body] without [taken] where the faces that stay close the gap with no new corner. A loop of the gap's rim that is a
 * hole in a face that stays goes, that face whole again: a hole filled, a pocket or a boss's walls gone. Where the rim
 * cuts across an edge between two faces that stay, as a pocket open to the side does and a notch in a rim, the pieces
 * of that edge left either side of the gap become one edge, on the curve they share. Null where the rim asks for more:
 * a corner the gap took with it, or faces that never met.
 */
internal class Fills(private val body: Body, private val taken: Set<Face>, private val tolerance: Tolerance) {
    private val gone: Set<Edge> = taken.flatMapTo(LinkedHashSet()) { it.edges }

    private val rim: Set<Vertex> = gone.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }

    private val kept: List<Face> = body.faces.filterNot { it in taken }

    /** An end of an [edge] that stays, left [at] the gap's rim. */
    private class Stub(val edge: Edge, val at: Vertex) {
        val far: Vertex get() = if (edge.startVertex === at) edge.endVertex else edge.startVertex
    }

    /** The [edge] two pieces left either side of the gap become, and whether each piece ran [along] it. */
    private class Join(val edge: Edge, val along: Map<Edge, Boolean>, val pieces: Pair<Edge, Edge>) {
        fun other(piece: Edge): Edge = if (pieces.first === piece) pieces.second else pieces.first
    }

    /** A [coedge] of a face that stays, and the one that came [next] in its loop. */
    private class Use(val coedge: Coedge, val next: Coedge)

    fun result(): Body? {
        val joins = joins() ?: return null
        val faces = kept.map { face -> if (face.edges.any(gone::contains)) rebuilt(face, joins) ?: return null else face }
        return Body(faces).takeIf { faces.indices.any { faces[it] !== kept[it] } }
    }

    /** Each piece of an edge left at the gap with what it and the piece across the gap become; null where one has none across. */
    private fun joins(): Map<Edge, Join>? {
        val stubs = body.edges.filterNot { it in gone }.flatMap { edge ->
            listOf(edge.startVertex, edge.endVertex).distinct().filter { it in rim }.map { Stub(edge, it) }
        }
        val across = stubs.associateWith { stub -> stubs.singleOrNull { it.at !== stub.at && continues(stub.edge, it.edge) } }
        val paired = across.all { (stub, other) -> other != null && across[other] === stub }
        if (!paired || stubs.groupBy { it.edge }.values.any { it.size == 2 && across[it.first()] !== it.last() }) return null
        return across.entries.filter { (stub, other) -> stubs.indexOf(stub) < stubs.indexOf(other) }.flatMap { (stub, other) ->
            val joined = joined(stub, checkNotNull(other)) ?: return null
            listOf(stub.edge to joined, other.edge to joined)
        }.toMap()
    }

    /** Whether [other] lies between the two faces [edge] does, on its curve: a piece of the one edge the gap cut. */
    private fun continues(edge: Edge, other: Edge): Boolean {
        val between = body.facesOf.getValue(edge)
        val same = between.size == 2 && between.toSet().size == 2 && body.facesOf.getValue(other).toSet() == between.toSet()
        return same && listOf(other.start, (other.start + other.end) / 2, other.end).all { t ->
            val p = other.curve.point(t)
            edge.curve.point(edge.curve.parameter(p)).distanceTo(p) <= tolerance.linear
        }
    }

    /** The one edge from the far end of [stub]'s piece across the gap to the far end of [other]'s, on the first's curve. */
    private fun joined(stub: Stub, other: Stub): Join? {
        val (piece, curve) = stub.edge to stub.edge.curve
        val period = curve.period
        val onward = piece.endVertex === stub.at
        val to = curve.parameter(other.far.position)
        val edge = when {
            piece === other.edge -> period?.let { Edge(curve, piece.start, piece.start + it, piece.startVertex, piece.startVertex) }
            onward ->
                (period?.let { wrapped(to, piece.end, it) } ?: to).takeIf { it > piece.end }
                    ?.let { Edge(curve, piece.start, it, stub.far, other.far) }
            else ->
                (period?.let { wrapped(to, piece.start - it, it) } ?: to).takeIf { it < piece.start }
                    ?.let { Edge(curve, it, piece.end, other.far, stub.far) }
        } ?: return null
        return Join(edge, mapOf(piece to true, other.edge to runsAlong(curve, other.edge)), piece to other.edge)
    }

    /** Whether [edge], which lies on [curve], runs the way [curve] does. */
    private fun runsAlong(curve: Curve, edge: Edge): Boolean {
        val middle = (edge.start + edge.end) / 2
        return (curve.derivative(curve.parameter(edge.curve.point(middle))) dot edge.curve.derivative(middle)) > 0.0
    }

    /**
     * [face] without the gap's rim: its loops made of the rim alone gone, where they are holes in it, and the rest
     * walked from use to use, across the gap from each piece of a joined edge to the piece it is joined with.
     */
    private fun rebuilt(face: Face, joins: Map<Edge, Join>): Face? {
        val (rims, others) = face.loops.partition { loop -> loop.coedges.all { it.edge in gone } }
        val uses = others.flatMap { loop ->
            loop.coedges.indices.map { Use(loop.coedges[it], loop.coedges[(it + 1) % loop.coedges.size]) }
        }.filterNot { it.coedge.edge in gone }.associateBy { it.coedge }
        val after = acrossTheGap(uses, joins)?.takeIf { rims.all { BodyCheck.hole(face, it) } } ?: return null
        val begins = uses.values.filterNot { use -> after.any { (leaving, arriving) -> arriving === use && leaving !== use } }
        val walks = begins.fold(emptyList<List<Use>>()) { walks, begin ->
            if (walks.any { begin in it }) walks else walks.plusElement(walk(begin, uses, after))
        }
        val loops = walks.map { walk -> Loop(walk.map { placed(it.coedge, joins) }) }
        return Face(face.surface, face.forward, loops, face.name, face.origins).takeIf { walks.sumOf { it.size } == begins.size }
    }

    /** Each of [uses] that runs into the gap with the use that comes out of it across: the other piece of its joined edge. */
    private fun acrossTheGap(uses: Map<Coedge, Use>, joins: Map<Edge, Join>): Map<Use, Use>? =
        uses.values.filter { it.next.edge in gone }.associateWith { use ->
            val piece = joins[use.coedge.edge]?.other(use.coedge.edge)
            uses.values.singleOrNull { it.coedge.edge === piece } ?: return null
        }

    /** The uses of one loop from [begin]: each followed by the next in its loop, or by what follows the piece across the gap. */
    private fun walk(begin: Use, uses: Map<Coedge, Use>, after: Map<Use, Use>): List<Use> = generateSequence(begin) { use ->
        val arrives = after[use] ?: use
        uses[arrives.next]?.takeIf { it !== begin }
    }.take(uses.size).toList()

    private fun placed(coedge: Coedge, joins: Map<Edge, Join>): Coedge =
        joins[coedge.edge]?.let { join -> Coedge(join.edge, coedge.forward == join.along.getValue(coedge.edge)) } ?: coedge
}
