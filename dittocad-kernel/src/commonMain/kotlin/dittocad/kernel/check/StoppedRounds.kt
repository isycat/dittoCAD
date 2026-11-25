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
internal object StoppedRounds {
    /** The fillet [round] stopped at [at] partway along the edge between [sides], which runs on from there as [sharp]. */
    class Stopped(val round: Face, val sides: List<Face>, val sharp: Edge, val at: Vec3)

    /** The fillets of [body] stopped partway along the edges they round. */
    fun of(body: Body): List<Stopped> {
        val across = body.facesOf
        return body.faces.filter { it.surface is Cylinder || it.surface is Torus }.mapNotNull { round -> stopped(round, across) }
    }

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
        val rails = railsOf(round, across)
        val sides = rails.map { it.second }.distinct()
        if (sides.size != SIDES) return null
        val ends = round.edges.filter { edge -> rails.none { it.first === edge } }
        val endFaces = ends.flatMap { across[it].orEmpty() }.filter { it !== round && it !in sides }
        val corners = (listOf(round) + endFaces).flatMap { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }.toSet()
        val (a, b) = sides
        val sharp = a.edges.filter { edge -> edge in b.edges && !smooth(a, b, edge) }
        return sharp.firstNotNullOfOrNull { edge ->
            listOf(edge.startVertex, edge.endVertex).firstOrNull { it in corners && runsOn(edge, it, rails.map { rail -> rail.first }) }
                ?.let { Stopped(round, sides, edge, it.position) }
        }
    }

    /** Whether [edge] leaves [vertex] the way the rails run there: on along the edge the fillet rounds. */
    private fun runsOn(edge: Edge, vertex: Vertex, rails: List<Edge>): Boolean {
        val way = if (vertex === edge.startVertex) edge.curve.derivative(edge.start) else edge.curve.derivative(edge.end)
        val near = { rail: Edge ->
            minOf(rail.startVertex.position.distanceTo(vertex.position), rail.endVertex.position.distanceTo(vertex.position))
        }
        val rail = rails.minBy(near)
        val nearStart = rail.startVertex.position.distanceTo(vertex.position) <= rail.endVertex.position.distanceTo(vertex.position)
        val along = rail.curve.derivative(if (nearStart) rail.start else rail.end)
        // A point edge, or a rail with no length, has no way to run.
        if (way.length <= 0.0 || along.length <= 0.0) return false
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

    private fun smooth(a: Face, b: Face, edge: Edge): Boolean = a.normalAt(edge.midpoint).distanceTo(b.normalAt(edge.midpoint)) <= SMOOTH

    /** A fillet's two sides. */
    private const val SIDES = 2

    /** How nearly, as one less a cosine, two ways are one. */
    private const val PARALLEL = 1e-6

    /** How far off a torus's axis a circle's centre may lie and still turn round it. */
    private const val AXIS = 1e-6

    /** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
    private const val SMOOTH = 1e-4
}
