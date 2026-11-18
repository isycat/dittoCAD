package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The edges a double click on [start] selects, its chain of linked edges (owner, 2026-11-16, and the Wabeco round
 * table's rim, 2026-11-18): from each end, on through the corner to the edge of [edges] there that carries on
 * smoothly, turning less than [smooth] radians, as the arcs of a circle a file wrote in pieces do; where none does, to
 * the edge that turns least of those that bound the reference face and leave the corner within [limit] radians of its
 * plane there; until none does or the chain closes. A seam, an edge with one face on both its sides, is never taken.
 * The reference face is [reference] where it bounds the edge (one selected before), else the edge's face the view,
 * looking along [facing], sees most squarely at the edge's middle: a box's top loop is one chain, which the upright
 * edges leave, and a rim in arcs is its whole circle, which the edges down the wall between them leave.
 */
fun edgeChain(
    start: Pickables.Drawn,
    edges: List<Pickables.Drawn>,
    reference: FaceKey?,
    facing: Vec3,
    limit: Double = CHAIN_LIMIT,
    smooth: Double = SMOOTH_LIMIT,
): List<EdgeKey> {
    val edge = start.key.edge
    if (edge.isClosed) return listOf(start.key)
    val middle = edge.midpoint
    val face = reference?.takeIf { it in start.faces } ?: start.faces.maxByOrNull { abs(normalOf(it, middle) dot facing) }
        ?: return listOf(start.key)
    val within = sin(limit)
    val straight = cos(smooth)
    val atCorner = edges.filter { drawn -> drawn.key.body == start.key.body && !drawn.key.edge.isClosed && drawn.faces.distinct().size > 1 }
        .flatMap { listOf(it.key.edge.startVertex to it, it.key.edge.endVertex to it) }
        .groupBy({ it.first }, { it.second })
    val taken = mutableSetOf(start.key)
    var closes = false

    fun walk(from: Vertex): List<EdgeKey> {
        val found = mutableListOf<EdgeKey>()
        var on = start
        var corner = from
        // Back at the start's other end, the chain has closed.
        val closed = if (from === edge.endVertex) edge.startVertex else edge.endVertex
        while (corner !== closed) {
            val ahead = -leaving(on, corner)
            val normal = normalOf(face, corner.position)
            val leaves = atCorner[corner].orEmpty().filter {
                it.key !in taken
            }.map { Triple(it, it.faces, leaving(it, corner)) }
            val onward = leaves.filter { (_, _, out) -> out dot ahead >= straight }
                .ifEmpty { leaves.filter { (_, faces, out) -> face in faces && abs(out dot normal) <= within } }
            val next = onward.maxByOrNull { (_, _, out) -> out dot ahead }?.first ?: return found
            taken += next.key
            found += next.key
            on = next
            corner = if (on.key.edge.startVertex === corner) on.key.edge.endVertex else on.key.edge.startVertex
        }
        closes = true
        return found
    }
    val ahead = walk(edge.endVertex).reversed()
    return ahead + start.key + if (closes) emptyList() else walk(edge.startVertex)
}

/**
 * Which way [drawn]'s edge leaves [corner], one of its ends, as a unit vector: its curve's tangent there, turned the way
 * the edge as drawn runs from that end. The parameters alone do not say it: an arc of a circle may end past where the
 * circle's parameter starts again, as a file's rim in arcs does.
 */
private fun leaving(drawn: Pickables.Drawn, corner: Vertex): Vec3 {
    val edge = drawn.key.edge
    val atStart = edge.startVertex === corner
    val way = edge.curve.derivative(if (atStart) edge.start else edge.end).normalized()
    val points = drawn.points.takeIf { it.size >= 2 } ?: return if (atStart) way else -way
    val (end, next) = if (points.first().distanceTo(corner.position) <= points.last().distanceTo(corner.position)) {
        points[0] to points[1]
    } else {
        points[points.size - 1] to points[points.size - 2]
    }
    return if (way dot (next - end) < 0) -way else way
}

/** The unit normal of [face]'s surface at [point], on or near it. */
private fun normalOf(face: FaceKey, point: Vec3): Vec3 = face.face.surface.let { it.normal(it.parameters(point)) }.normalized()

// How far, 10°, an edge may turn from the last and still carry on smoothly from it, as the pieces of a circle do.
private const val SMOOTH_LIMIT = PI / 18

// How far, 30°, an edge may leave the reference plane and the chain still run on through it.
private const val CHAIN_LIMIT = PI / 6
