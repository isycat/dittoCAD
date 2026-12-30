package dittocad.kernel.construct

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody

/**
 * [body] without [taken] where only two faces lie round them: the two run on until they meet, in one edge across the gap.
 * An edge they already met in that ends at the gap and at nothing else is a piece of that one, or was only ever the rim
 * of the gap, so it goes too and the new edge runs from its far end. Null where more faces lie round the gap, or the two
 * do not meet from one side of it to the other.
 */
internal class OneSeam(private val body: Body, private val taken: Set<Face>, private val tolerance: Tolerance) {
    /** The uses of one loop of [face] that lie on the gap, one after another, and [rest], those that follow them round. */
    private class Rim(val face: Face, val loop: Loop, val gap: List<Coedge>, val rest: List<Coedge>) {
        val from: Vertex get() = gap.first().startVertex
        val to: Vertex get() = gap.last().endVertex
    }

    fun result(): Body? {
        val gone = taken.flatMapTo(LinkedHashSet()) { it.edges }
        val beside = gone.flatMapTo(LinkedHashSet()) { body.facesOn(it) }.filter { it !in taken }.sortedWith(body.inBodyOrder)
        val rim = rims(beside, gone)?.first() ?: return null
        val spurs = listOf(rim.from, rim.to).mapNotNull { spurAt(it, gone, beside) }
        return rims(beside, gone + spurs)?.let { (first, second) -> joined(first, second) }
    }

    /** [body] with the two faces of the gap's rim, [first] and [second], brought together along the edge they meet in; null where they do not. */
    private fun joined(first: Rim, second: Rim): Body? {
        val seam = seam(first.face, second.face, first.from, first.to)
            ?.takeIf { second.from === first.to && second.to === first.from && it.edge.endGap <= maxOf(tolerance.linear, body.fit) }
            ?: return null
        val replaced = LinkedHashMap<Face, List<Face>>(taken.size + 2)
        taken.forEach { replaced[it] = emptyList() }
        replaced[first.face] = listOf(closed(first, seam))
        replaced[second.face] = listOf(closed(second, seam))
        return carriedBody(body, replaced, emptyList())
    }

    /** The use of the edge [a] and [b] meet in that runs [from] one end of the gap [to] the other; null where they do not. */
    private fun seam(a: Face, b: Face, from: Vertex, to: Vertex): Coedge? {
        val ends = listOf(from.position, to.position)
        val size = from.position.distanceTo(to.position)
        val curve = outcomeOf { sectionNear(a.surface, b.surface, from.position, size, tolerance, ends) }.orNull()
        return curve?.let { RoundBorders(tolerance).between(it, from, to) }
    }

    /** The edge the two faces [beside] the gap meet in that ends at [vertex] of its rim, where no other edge does; null otherwise. */
    private fun spurAt(vertex: Vertex, gone: Set<Edge>, beside: List<Face>): Edge? = body.edgesEnding(vertex).singleOrNull { it !in gone }
        ?.takeIf { body.facesOf.getValue(it).toSet() == beside.toSet() }

    /** Where each of the two faces [beside] borders the edges [gone]; null where they are not two, or one borders them in several places or all round. */
    private fun rims(beside: List<Face>, gone: Set<Edge>): List<Rim>? = beside.mapNotNull { rimOf(it, gone) }.takeIf {
        it.size == 2 &&
            beside.size == 2
    }

    private fun rimOf(face: Face, gone: Set<Edge>): Rim? {
        val loop = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge in gone } } ?: return null
        val uses = loop.coedges
        val begins = uses.indices.filter { uses[it].edge in gone && uses[(it + uses.size - 1) % uses.size].edge !in gone }
        val turned = begins.singleOrNull()?.let { uses.drop(it) + uses.take(it) } ?: return null
        val (gap, rest) = turned.partition { it.edge in gone }
        return Rim(face, loop, gap, rest)
    }

    private fun closed(rim: Rim, seam: Coedge): Face {
        val loops = rim.face.loops.map { loop ->
            if (loop === rim.loop) Loop(listOf(if (seam.startVertex === rim.from) seam else seam.reversed()) + rim.rest) else loop
        }
        return Face(rim.face.surface, rim.face.forward, loops, rim.face.name, rim.face.origins)
    }
}
