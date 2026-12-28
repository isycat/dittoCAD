package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/** The end of a fillet over a removed round follows its old supports along the wall that takes the round's place. */
internal class FilletTail(
    private val was: Body,
    private val made: Body,
    private val tolerance: Tolerance,
    private val incident: (Vertex) -> List<Edge> = made::edgesEnding,
) {
    private data class Span(val gone: FaceName, val wall: FaceName, val across: FaceName, val patch: FaceName)

    private val walls = mutableMapOf<FaceName, Set<FaceName>>()

    private fun wallsOf(name: FaceName): Set<FaceName> = walls.getOrPut(name) {
        Rounds.roundOf(was, name, tolerance)?.let { it.sides.first + it.sides.second }.orEmpty()
    }

    private fun spans(piece: Round): List<Span> = piece.pairs().flatMap { (a, b) ->
        val first = made.faceCalled(a)
        val second = made.faceCalled(b)
        if ((first == null) == (second == null)) return@flatMap emptyList()
        val (gone, across) = if (first == null) a to b else b to a
        wallsOf(gone).mapNotNull { wall ->
            val fresh = wall != across && made.faceCalled(wall) != null && Blends.edgesBetween(was, wall, across).isEmpty()
            if (fresh) Span(gone, wall, across, piece.face) else null
        }
    }

    fun continued(edges: List<Edge>, missing: List<Round>): List<Edge> {
        val bySides = missing.flatMap(::spans).groupBy { setOf(it.wall, it.across) }.ifEmpty { return emptyList() }
        fun span(edge: Edge) = bySides[made.facesOn(edge).mapTo(mutableSetOf()) { it.name }]?.singleOrNull()
        val seen = edges.toMutableSet()
        val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount()
        return edges.flatMap { edge ->
            val start = span(edge) ?: return@flatMap emptyList()
            listOf(edge.startVertex, edge.endVertex).filter { ends[it] == 1 }.flatMap { at ->
                follow(at, start, seen, ::span)
            }
        }
    }

    private fun follow(from: Vertex, first: Span, seen: MutableSet<Edge>, span: (Edge) -> Span?): List<Edge> {
        val run = mutableListOf<Edge>()
        var at = from
        var here = first
        while (true) {
            val face = was.faceCalled(here.patch) ?: break
            val next = incident(at).filterNot(seen::contains).mapNotNull { edge ->
                val part = span(edge) ?: return@mapNotNull null
                val along = part.wall == here.wall && part.gone == here.gone
                if (along && was.facesBeside(face).any { it.name == part.patch }) edge to part else null
            }.singleOrNull() ?: break
            seen += next.first
            run += next.first
            at = if (next.first.startVertex === at) next.first.endVertex else next.first.startVertex
            here = next.second
        }
        return run
    }
}
