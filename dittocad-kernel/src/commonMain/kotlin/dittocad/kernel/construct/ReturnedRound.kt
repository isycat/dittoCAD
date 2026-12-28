package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

// Reuse a lifted round only where the same pairs of walls still reach its boundary.
internal class ReturnedRound(private val made: Body, private val was: Body, private val fit: Tolerance) {
    fun restore(chain: List<Round>): Body? {
        val patches = chain.map { was.faceCalled(it.face) ?: return null }
        if (patches.isEmpty() || patches.any { made.facesCalled(it.name).isNotEmpty() }) return null
        val seam = chain.map { seamOf(it) ?: return null }.toSet()
        if (seam.size != patches.size) return null
        val edges = patches.flatMapTo(LinkedHashSet()) { it.edges }
        val sides = patches.flatMap(was::facesBeside).toSet() - patches.toSet()
        val boundary = sides.flatMap { face -> face.edges.filter { it in edges } }
        val pins = ends(boundary)
        val stubs = pins.flatMap(was::edgesEnding).toSet() - edges
        val trimmed = trim(seam, pins, stubs) ?: return null
        val walls = sides + stubs.flatMap(was::facesOn)
        val replacements = walls.associate { old -> stitched(old, edges, seam, trimmed) ?: return null }
        val result = carriedBody(made, replacements, patches)
        return result.takeIf { BodyCheck.wholeSince(it, listOf(made), fit) }
    }

    private fun seamOf(round: Round): Edge? = round.pairs().flatMap { (a, b) -> Blends.edgesBetween(made, a, b) }.distinct().singleOrNull()

    private fun stitched(old: Face, edges: Set<Edge>, seam: Set<Edge>, trimmed: Map<Edge, Edge>): Pair<Face, List<Face>>? {
        val face = made.facesCalled(old.name).singleOrNull() ?: return null
        val insert = old.loops.flatMap { it.coedges }.filter { it.edge in edges }
        return stitch(face, insert, seam, trimmed)?.let { face to listOf(it) }
    }

    private fun ends(edges: Collection<Edge>): Set<Vertex> = edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }

    private fun Body.names(edge: Edge): Set<FaceName> = facesOn(edge).mapTo(LinkedHashSet()) { it.name }

    private fun trim(seam: Set<Edge>, pins: Set<Vertex>, stubs: Set<Edge>): Map<Edge, Edge>? {
        val corners = ends(seam)
        val incoming = corners.flatMap(made::edgesEnding).toSet() - seam
        val byWalls = stubs.associateBy { was.names(it) }.toMutableMap()
        if (incoming.isEmpty() || incoming.size != stubs.size || byWalls.size != stubs.size) return null
        return incoming.associateWith { edge ->
            RoundWork.returnedEdges++
            byWalls.remove(made.names(edge))?.let { trimmed(edge, it, pins, corners) } ?: return null
        }
    }

    /** [edge] cut where [old], the edge it stands for, ends on the lifted round. */
    private fun trimmed(edge: Edge, old: Edge, pins: Set<Vertex>, corners: Set<Vertex>): Edge? {
        val pin = listOf(old.startVertex, old.endVertex).singleOrNull { it in pins } ?: return null
        val at = edge.parameterOf(pin.position)
        val (starts, ends) = (edge.startVertex in corners) to (edge.endVertex in corners)
        return when {
            edge.curve.point(at).distanceTo(pin.position) > fit.linear -> null
            starts && !ends && at < edge.end -> Edge(edge.curve, at, edge.end, pin, edge.endVertex)
            ends && !starts && at > edge.start -> Edge(edge.curve, edge.start, at, edge.startVertex, pin)
            else -> null
        }
    }

    private fun stitch(face: Face, insert: List<Coedge>, seam: Set<Edge>, trimmed: Map<Edge, Edge>): Face? {
        val next = insert.associateBy { it.startVertex }.toMutableMap()
        if (next.size != insert.size) return null
        val loops = face.loops.map { loop ->
            val rest = loop.coedges.filter { it.edge !in seam }.map { use ->
                trimmed[use.edge]?.let { Coedge(it, use.forward) } ?: use
            }
            Loop(filled(rest, next) ?: return null)
        }
        return if (next.isEmpty()) face.withLoops(loops) else null
    }

    /** [rest] with the gaps between its coedges closed out of [next], each taken by where it starts. */
    private fun filled(rest: List<Coedge>, next: MutableMap<Vertex, Coedge>): List<Coedge>? {
        if (rest.isEmpty()) return null
        return buildList {
            rest.forEachIndexed { index, use ->
                add(use)
                val end = rest[(index + 1) % rest.size].startVertex
                while (last().endVertex !== end) add(next.remove(last().endVertex) ?: return null)
            }
        }
    }
}
