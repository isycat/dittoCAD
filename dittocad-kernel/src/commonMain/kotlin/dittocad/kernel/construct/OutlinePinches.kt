package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/**
 * A volume swept as far as two straight walls facing each other across a gap meet: the slot between them closes along a
 * line, as a T-slot's leaning flanks do under a table's top moved out. Where two straight edges of the volume's far
 * [end] run back along each other no further apart than [hair], they become one edge, shared by the two walls, as far as
 * they face each other, and the end goes on round what is left of its outline.
 */
internal class OutlinePinches(private val body: Body, private val end: FaceName, private val hair: Double) {
    /** The volume with its end's closed gaps shut; null where no two edges face each other so or the end is left in pieces. */
    fun result(): Body? {
        var made = body
        var shut = false
        while (true) {
            made = shutOne(made) ?: break
            shut = true
        }
        return made.takeIf { shut }
    }

    private fun endOf(of: Body): Face? = of.faceCalled(end)

    /** [of] with one pair of its end's edges that face each other made one as far as they do, null where there is none. */
    private fun shutOne(of: Body): Body? {
        val face = endOf(of) ?: return null
        val straight = face.loops.flatMap { it.coedges }.filter { it.edge.curve is Line }
        straight.forEachIndexed { index, one ->
            straight.drop(index + 1).forEach { other -> Facing.of(one, other, hair)?.let { return shut(of, face, it) } }
        }
        return null
    }

    private fun shut(of: Body, face: Face, facing: Facing): Body? {
        val merged = facing.merged
        val moved = LinkedHashMap<Edge, Edge>()
        val kept = { edge: Edge ->
            val (start, stop) = (merged[edge.startVertex] ?: edge.startVertex) to (merged[edge.endVertex] ?: edge.endVertex)
            if (start === edge.startVertex && stop === edge.endVertex) {
                edge
            } else {
                moved.getOrPut(edge) { Edge(edge.curve, edge.start, edge.end, start, stop) }
            }
        }
        val onto = { use: Coedge ->
            facing.pieces[use.edge]?.let { run -> if (use == run.of) run.uses else run.uses.asReversed().map(Coedge::reversed) }
                ?: listOf(Coedge(kept(use.edge), use.forward))
        }
        val outline = linked(face.loops.flatMap { it.coedges }.flatMap(onto).filter { it.edge !== facing.shared }) ?: return null
        val replaced = affectedFaces(of, face, facing).associateWith { each ->
            val updated = if (each === face) {
                face.withLoops(outline)
            } else {
                each.withLoops(each.loops.map { Loop(it.coedges.flatMap(onto)) })
            }
            listOf(updated)
        }
        return if (of.motion == null) {
            carriedBody(of, replaced, emptyList())
        } else {
            Body(of.faces.flatMap { replaced[it] ?: listOf(it) }, of.motion)
        }
    }

    private fun affectedFaces(of: Body, face: Face, facing: Facing): Set<Face> = LinkedHashSet<Face>().apply {
        add(face)
        facing.pieces.keys.forEach { addAll(of.facesOn(it)) }
        facing.merged.keys.forEach { addAll(of.facesAt[it].orEmpty()) }
    }

    /** The loops [uses] run round, one after another; null where they do not link up or a corner leaves which way open. */
    private fun linked(uses: List<Coedge>): List<Loop>? {
        val from = uses.associateBy { it.startVertex }
        if (from.size != uses.size || uses.mapTo(LinkedHashSet()) { it.endVertex } != from.keys) return null
        val left = LinkedHashSet(uses)
        val loops = ArrayList<Loop>()
        while (left.isNotEmpty()) {
            loops += Loop(generateSequence(left.first()) { from.getValue(it.endVertex) }.takeWhile(left::remove).toList())
        }
        return loops
    }
}

/**
 * Two straight edges of a flat face's outline, [one] and [other], run opposite ways along each other, as far as they face
 * each other: from [first] to [last] the way [one] runs, midway between them.
 */
private class Facing(
    private val one: Coedge,
    private val other: Coedge,
    private val first: Vertex,
    private val last: Vertex,
    hair: Double,
) {
    /** What an edge of the two is made of: [uses], one after another the way its use [of] runs. */
    class Run(val of: Coedge, val uses: List<Coedge>)

    /** The one edge the two are as far as they face each other. */
    val shared = between(first, last)

    /** The corners of the two edges that lie where their facing begins or ends, each with the corner it becomes. */
    val merged: Map<Vertex, Vertex> = listOf(one.startVertex, other.endVertex).filter { it.position.distanceTo(first.position) <= hair }
        .associateWith { first } +
        listOf(one.endVertex, other.startVertex).filter { it.position.distanceTo(last.position) <= hair }.associateWith { last }

    val pieces: Map<Edge, Run> = mapOf(
        one.edge to Run(one, run(one, Coedge(shared, forward = true))),
        other.edge to Run(other, run(other, Coedge(shared, forward = false))),
    )

    /** [use] split round [middle], the part of it that is the [shared] edge. */
    private fun run(use: Coedge, middle: Coedge): List<Coedge> = listOfNotNull(
        use.startVertex.takeIf { it !in merged }?.let { Coedge(between(it, middle.startVertex), forward = true) },
        middle,
        use.endVertex.takeIf { it !in merged }?.let { Coedge(between(middle.endVertex, it), forward = true) },
    )

    private fun between(from: Vertex, to: Vertex): Edge {
        val way = to.position - from.position
        return Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
    }

    companion object {
        /** How [one] and [other] face each other no further apart than [hair], null where they do not for longer than that. */
        fun of(one: Coedge, other: Coedge, hair: Double): Facing? {
            val way = one.endVertex.position - one.startVertex.position
            val back = other.endVertex.position - other.startVertex.position
            if (minOf(way.length, back.length) <= hair || (way dot back) >= 0.0) return null
            val along = way.normalized()
            val at = { p: Vec3 -> (p - one.startVertex.position) dot along }
            val from = maxOf(0.0, at(other.endVertex.position))
            val to = minOf(way.length, at(other.startVertex.position))
            if (to - from <= hair) return null
            val across = back.normalized()
            val ends = listOf(from, to).mapNotNull { distance ->
                val p = one.startVertex.position + along * distance
                val foot = other.startVertex.position + across * ((p - other.startVertex.position) dot across)
                Vertex((p + foot) / 2.0).takeIf { p.distanceTo(foot) <= hair }
            }
            return if (ends.size == 2) Facing(one, other, ends.first(), ends.last(), hair) else null
        }
    }
}
