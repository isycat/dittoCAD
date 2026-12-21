package dittocad.kernel.construct

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import kotlin.math.abs

internal class CrossingWalls(private val body: Body, private val seed: Face, private val tolerance: Tolerance) {
    fun join(caps: List<Face>, steps: List<Face>, walls: Map<Face, Face>, out: Boolean): Body? {
        if (steps.any { body.facesCalled(it.name).isNotEmpty() }) return null
        val replacements = walls.mapValues { listOf(it.value) } + (seed to caps)
        val made = carriedBody(body, replacements, steps)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
            ?: trimmed(caps, steps, walls, out)
    }

    private fun trimmed(caps: List<Face>, steps: List<Face>, walls: Map<Face, Face>, out: Boolean): Body? {
        val shell = steps + caps
        val incident = seed.edges.flatMapTo(mutableSetOf(), body::facesOn)
        val obstacles = shell.flatMap { body.facesMeeting(it.bounds, tolerance.linear) }.distinct().filterNot { it in incident }
        if (obstacles.isEmpty()) return null
        return outcomeOf {
            val fixed = Body(obstacles)
            val moving = Body(shell)
            val local = Tolerance.DEFAULT.over(fixed, moving)
            val cuts = Arrangement(fixed, moving, local)
            val boundary = Boundary(cuts, obstacles + shell, out)
            val trimmed = boundary.kept() ?: return@outcomeOf null
            val uses = trimmed.values.flatten().flatMap { it.edges }.groupingBy { it }.eachCount()
            val edges = uses.filterValues { it == 1 }.keys
            val repaired = walls.mapValues { (_, wall) -> boundary.rebuilt(wall, edges) }
            val moved = caps.flatMap(trimmed::getValue)
            if (moved.isEmpty() && steps.none { trimmed.getValue(it).isNotEmpty() }) return@outcomeOf null
            val changed = obstacles.filterNot { it === trimmed[it]?.singleOrNull() }.associateWith(trimmed::getValue)
            val replacements = changed + repaired + (seed to moved)
            val made = carriedBody(body, replacements, steps.flatMap(trimmed::getValue))
            made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }.orNull()
    }

    private inner class Boundary(val cuts: Arrangement, val faces: List<Face>, val out: Boolean) {
        private val owners = faces.flatMap { face ->
            val rim = face.loops.flatMap { loop -> loop.coedges.flatMap(cuts::piecesOf) }.map { it.edge }
            (cuts.crossings(face) + rim).map { it to face }
        }.groupBy({ it.first }, { it.second })
        private val tested = faces.flatMapTo(mutableSetOf()) { it.edges }

        fun kept(): Map<Face, List<Face>>? {
            if (faces.none { cuts.crossings(it).isNotEmpty() }) return null
            val parts = faces.associateWith { face ->
                val seams = cuts.crossings(face).map { edge -> oriented(face, edge) ?: return null }
                val rim = face.loops.flatMap { loop ->
                    val uses = loop.coedges.flatMap(cuts::piecesOf)
                    surviving(uses, seams) ?: return null
                }
                if (seams.isEmpty() && face.edges.all(cuts::keepsWhole)) listOf(face) else regions(face, rim + seams)
            }
            return continued(parts)
        }

        // Every piece shared across a cut wall determines the side of its untouched neighbour.
        private fun continued(parts: Map<Face, List<Face>>): Map<Face, List<Face>>? {
            val queue = ArrayDeque<Pair<Face, Boolean>>()
            seedContinued(parts, queue)
            val found = mutableMapOf<Face, Boolean>()
            while (queue.isNotEmpty()) {
                val (face, keep) = queue.removeFirst()
                val earlier = found[face]
                if (earlier != null) {
                    if (earlier != keep) return null
                    continue
                }
                found[face] = keep
                parts.getValue(face).forEach { part -> part.edges.forEach { enqueueAcross(queue, face, it, keep) } }
            }
            return parts.mapValues { (face, pieces) -> if (found[face] == false) emptyList() else pieces }
        }

        private fun seedContinued(parts: Map<Face, List<Face>>, queue: ArrayDeque<Pair<Face, Boolean>>) {
            for ((face, pieces) in parts) {
                if (cuts.crossings(face).isEmpty()) continue
                val kept = pieces.flatMapTo(mutableSetOf()) { it.edges }
                face.loops.forEach { loop ->
                    loop.coedges.flatMap(cuts::piecesOf).forEach { enqueueAcross(queue, face, it.edge, it.edge in kept) }
                }
            }
        }

        private fun enqueueAcross(queue: ArrayDeque<Pair<Face, Boolean>>, face: Face, piece: Edge, keep: Boolean) {
            for (other in owners.getValue(piece)) {
                if (other !== face && cuts.crossings(other).isEmpty()) queue.add(other to keep)
            }
        }

        private fun oriented(face: Face, edge: Edge): Coedge? {
            val other = owners.getValue(edge).singleOrNull { it !== face } ?: return null
            val point = edge.midpoint
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            val side = (face.normalAt(point) cross tangent) dot other.normalAt(point)
            if (abs(side) <= tolerance.angular * tangent.length) return null
            return Coedge(edge, (side > 0.0) == out)
        }

        fun rebuilt(wall: Face, edges: Set<Edge>): List<Face> {
            val boundary = wall.loops.flatMap { loop ->
                loop.coedges.flatMap { use ->
                    if (use.edge in tested) cuts.piecesOf(use).filter { it.edge in edges } else listOf(use)
                }
            }
            return regions(wall, boundary)
        }
    }

    private fun regions(face: Face, uses: List<Coedge>): List<Face> {
        val loops = RegionTracer(face.surface, face.forward, tolerance).trace(uses, emptyList())
        val name = if (loops.size == 1) face.name else pieceName(face.name, listOf(seed.name))
        return disambiguated(loops.map { Face(face.surface, face.forward, it, name, face.origins) })
    }

    private fun surviving(rim: List<Coedge>, seams: List<Coedge>): List<Coedge>? {
        val starts = seams.mapTo(mutableSetOf()) { it.startVertex }
        val ends = seams.mapTo(mutableSetOf()) { it.endVertex }
        val first = rim.indexOfFirst { it.startVertex in ends && it.startVertex !in starts }
        if (first < 0) return rim.takeIf { rim.none { it.startVertex in starts && it.startVertex !in ends } }
        var keep = false
        return rim.indices.mapNotNull { i ->
            val use = rim[(first + i) % rim.size]
            val vertex = use.startVertex
            val start = vertex in starts
            val end = vertex in ends
            if (start != end) {
                if (keep == end) return null
                keep = end
            }
            use.takeIf { keep }
        }.takeUnless { keep }
    }
}
