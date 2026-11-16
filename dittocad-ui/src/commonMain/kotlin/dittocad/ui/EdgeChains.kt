package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The edges a double click on [start] selects, its chain of linked edges (owner, 2026-11-16): from each end, on through
 * the corner to the edge of [edges] there that turns least, while that edge leaves the corner within [limit] radians
 * of the reference plane, until none does or the chain closes. The reference plane is [reference]'s where that face
 * bounds the edge (one selected before), else that of the edge's face the view, looking along [facing], sees most
 * squarely, both taken at the edge's middle: a box's top loop is one chain, which the upright edges leave.
 */
fun edgeChain(
    start: Pickables.Drawn,
    edges: List<Pickables.Drawn>,
    reference: FaceKey?,
    facing: Vec3,
    limit: Double = CHAIN_LIMIT,
): List<EdgeKey> {
    val edge = start.key.edge
    if (edge.isClosed) return listOf(start.key)
    val middle = edge.midpoint
    val normal = (reference?.takeIf { it in start.faces } ?: start.faces.maxByOrNull { abs(normalOf(it, middle) dot facing) })
        ?.let { normalOf(it, middle) } ?: return listOf(start.key)
    val within = sin(limit)
    val atCorner = edges.filter { it.key.body == start.key.body && !it.key.edge.isClosed }
        .flatMap { listOf(it.key.edge.startVertex to it, it.key.edge.endVertex to it) }
        .groupBy({ it.first }, { it.second })
    val taken = mutableSetOf(start.key)

    fun walk(from: Vertex): List<EdgeKey> {
        val found = mutableListOf<EdgeKey>()
        var on = edge
        var corner = from
        while (true) {
            val ahead = -leaving(on, corner)
            val next = atCorner[corner].orEmpty().filter { it.key !in taken }
                .map { it.key to leaving(it.key.edge, corner) }
                .filter { (_, out) -> abs(out dot normal) <= within }
                .maxByOrNull { (_, out) -> out dot ahead }?.first ?: return found
            taken += next
            found += next
            on = next.edge
            corner = if (on.startVertex === corner) on.endVertex else on.startVertex
        }
    }
    return walk(edge.endVertex).reversed() + start.key + walk(edge.startVertex)
}

/** Which way [edge] leaves [corner], one of its ends, as a unit vector. */
private fun leaving(edge: Edge, corner: Vertex): Vec3 {
    val forward = if (edge.end >= edge.start) 1.0 else -1.0
    val way = if (edge.startVertex === corner) edge.curve.derivative(edge.start) * forward else -edge.curve.derivative(edge.end) * forward
    return way.normalized()
}

/** The unit normal of [face]'s surface at [point], on or near it. */
private fun normalOf(face: FaceKey, point: Vec3): Vec3 = face.face.surface.let { it.normal(it.parameters(point)) }.normalized()

// How far, 30°, an edge may leave the reference plane and the chain still run on through it.
private const val CHAIN_LIMIT = PI / 6
