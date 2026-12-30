package dittocad.kernel.check

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * Where a fillet stops partway along the edge it rounds: its two faces still meet in a sharp edge that runs on from
 * the fillet's end, along its rails. That is no defect of a solid on its own: a block whose rounded corner is joined
 * onto another block below it has one. It is one where what stopped the fillet was taken away: a later round stopped
 * on an earlier one keeps its flat end once the earlier one is taken from under it, though nothing stops it there now
 * ([dittocad.kernel.construct.Rounds.remove] refuses that).
 *
 * A fillet here is a face on a cylinder or a torus running smoothly into a face along each of two edges that run along
 * its axis or round it, its rails. Its end is any edge of it that is no rail, with the faces across those [ends].
 */
internal object StoppedRoundsWork {
    @Volatile
    var checked = 0L
        internal set

    internal fun checked() {
        checked++
    }
}

internal object StoppedRounds {
    /** The fillet [round] stopped at [at] partway along the edge between [sides], which runs on from there as [sharp]. */
    class Stopped(val round: Face, val sides: List<Face>, val sharp: Edge, val at: Vec3)

    /** The fillets of [body] stopped partway along the edges they round. */
    fun of(body: Body): List<Stopped> = of(body, body.faces)

    /** Those of [candidates] of [body] that are fillets stopped partway along the edges they round. */
    fun of(body: Body, candidates: Collection<Face>): List<Stopped> {
        val across = body.facesOf
        return candidates.filter { it.surface is Cylinder || it.surface is Torus }.mapNotNull { round -> stopped(round, across) }
    }

    /** [round] as a stopped fillet of [body], or null where it is none. */
    fun stoppedAt(body: Body, round: Face): Stopped? =
        if (round.surface is Cylinder || round.surface is Torus) stopped(round, body.facesOf) else null

    /** The faces across the ends of the fillet [round] of [body], each edge of it that is no rail; empty where it is no fillet. */
    fun ends(body: Body, round: Face): List<Face> {
        val across = body.facesOf
        val rails = railsOf(round, across)
        if (rails.map { it.second }.distinct().size != SIDES) return emptyList()
        return round.edges.filter { edge -> rails.none { it.first === edge } }.flatMap { across[it].orEmpty() }
            .filter { it !== round && rails.none { rail -> rail.second === it } }.distinct()
    }

    private fun railsOf(round: Face, across: Map<Edge, List<Face>>): List<Pair<Edge, Face>> = round.edges.mapNotNull { edge ->
        across[edge]?.firstOrNull { it !== round }?.takeIf { smooth(round, it, edge) && runsAlong(round, edge) }?.let { edge to it }
    }

    private fun stopped(round: Face, across: Map<Edge, List<Face>>): Stopped? {
        StoppedRoundsWork.checked()
        val rails = railsOf(round, across)
        val sides = rails.map { it.second }.distinct()
        if (sides.size != SIDES) return null
        val (a, b) = sides
        val (smaller, other) = if (a.edges.size <= b.edges.size) a to b else b to a
        val sharp = smaller.edges.filter { edge ->
            StoppedRoundWork.edgeChecked()
            val adjacent = across[edge]
            adjacent != null && other in adjacent && !smooth(a, b, edge)
        }
        if (sharp.isEmpty()) return null
        val ends = round.edges.filter { edge -> rails.none { it.first === edge } }
        val endFaces = ends.flatMap { across[it].orEmpty() }.filter { it !== round && it !in sides }
        val corners = LinkedHashSet<Vertex>().also { set ->
            addVertices(round, set)
            endFaces.forEach { addVertices(it, set) }
        }
        val railEdges = rails.map { it.first }
        return sharp.firstNotNullOfOrNull { edge ->
            val at = when {
                edge.startVertex in corners && runsOn(edge, edge.startVertex, railEdges) -> edge.startVertex
                edge.endVertex in corners && runsOn(edge, edge.endVertex, railEdges) -> edge.endVertex
                else -> null
            }
            at?.let { Stopped(round, sides, edge, it.position) }
        }
    }

    private fun addVertices(face: Face, into: MutableSet<Vertex>) {
        for (edge in face.edges) {
            into.add(edge.startVertex)
            into.add(edge.endVertex)
        }
    }

    /** Whether [edge] leaves [vertex] the way the rails run there: on along the edge the fillet rounds. */
    private fun runsOn(edge: Edge, vertex: Vertex, rails: List<Edge>): Boolean {
        val way = if (vertex === edge.startVertex) edge.curve.derivative(edge.start) else edge.curve.derivative(edge.end)
        if (way.length <= 0.0) return false
        val pos = vertex.position
        var bestRail = rails[0]
        var bestDistance = Double.POSITIVE_INFINITY
        var bestNearStart = true
        for (rail in rails) {
            val startDist = rail.startVertex.position.distanceTo(pos)
            val endDist = rail.endVertex.position.distanceTo(pos)
            val nearStart = startDist <= endDist
            val dist = if (nearStart) startDist else endDist
            if (dist < bestDistance) {
                bestDistance = dist
                bestRail = rail
                bestNearStart = nearStart
            }
        }
        val along = bestRail.curve.derivative(if (bestNearStart) bestRail.start else bestRail.end)
        // A point edge, or a rail with no length, has no way to run.
        if (along.length <= 0.0) return false
        return abs(abs(way.normalized() dot along.normalized()) - 1.0) <= PARALLEL
    }

    /** Whether [edge] runs as a fillet's rail does on [round]'s surface: along a cylinder's axis, round a torus's. */
    private fun runsAlong(round: Face, edge: Edge): Boolean = when (val surface = round.surface) {
        is Cylinder -> (edge.curve as? Line)?.let { line ->
            line.direction.length > 0.0 && abs(abs(line.direction.normalized() dot surface.frame.z) - 1.0) <= PARALLEL
        } == true
        is Torus -> (edge.curve as? Circle)?.let { circle ->
            abs(abs(circle.frame.z dot surface.frame.z) - 1.0) <= PARALLEL &&
                ((circle.frame.origin - surface.frame.origin) cross surface.frame.z).length <= AXIS
        } == true
        else -> false
    }

    private fun smooth(a: Face, b: Face, edge: Edge): Boolean = a.normalAtMiddleOf(edge).distanceTo(b.normalAtMiddleOf(edge)) <= SMOOTH

    /** A fillet's two sides. */
    private const val SIDES = 2

    /** How nearly, as one less a cosine, two ways are one. */
    private const val PARALLEL = 1e-6

    /** How far off a torus's axis a circle's centre may lie and still turn round it. */
    private const val AXIS = 1e-6

    /** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
    private const val SMOOTH = 1e-4
}

/** Counted work inside [StoppedRounds]: never timed. */
internal object StoppedRoundWork {
    @Volatile
    var edgeChecks = 0L
        private set

    fun edgeChecked() {
        edgeChecks++
    }
}
