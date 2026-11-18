package dittocad.kernel.topology

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Chains of linked edges on a body: what a double click on an edge selects (owner, 2026-11-16), and what a blend that
 * holds such a chain blends of the body as the features before it leave it, so a feature put before the blend, as a
 * corner round, adds the edges it makes to the chain as picking it then would have (report 642).
 */
object EdgeChains {
    /** How far, 10°, an edge may turn from the last and still carry on smoothly from it, as the pieces of a circle do. */
    const val SMOOTH_LIMIT = PI / 18

    /** How far, 30°, an edge may leave the reference plane and the chain still run on through it. */
    const val CHAIN_LIMIT = PI / 6

    /**
     * The chain of the edges of [faces], a body's, that [start] is in, [start] among them, in order along it: from each end, on through the
     * corner to the edge there that carries on smoothly, turning less than [smooth] radians, as the arcs of a circle a
     * file wrote in pieces do; where none does, to the edge that turns least of those that bound [reference] and leave
     * the corner within [limit] radians of its plane there; until none does or the chain closes. A seam, an edge with
     * one face on both its sides, is never taken. A box's top loop is one chain round its
     * top face, which the upright edges leave.
     */
    fun chainOf(faces: List<Face>, start: Edge, reference: Face, limit: Double = CHAIN_LIMIT, smooth: Double = SMOOTH_LIMIT): List<Edge> {
        if (start.isClosed) return listOf(start)
        val facesOf = faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val atCorner = facesOf.keys.filter { edge -> !edge.isClosed && facesOf[edge].orEmpty().distinct().size > 1 }
            .flatMap { listOf(it.startVertex to it, it.endVertex to it) }
            .groupBy({ it.first }, { it.second })
        val within = sin(limit)
        val straight = cos(smooth)
        val taken = mutableSetOf(start)
        var closes = false

        fun walk(from: Vertex): List<Edge> {
            val found = mutableListOf<Edge>()
            var on = start
            var corner = from
            // Back at the start's other end, the chain has closed.
            val closed = if (from === start.endVertex) start.startVertex else start.endVertex
            while (corner !== closed) {
                val ahead = -leaving(on, corner)
                val normal = normalOf(reference, corner.position)
                val leaves = atCorner[corner].orEmpty().filter { it !in taken }.map { it to leaving(it, corner) }
                val onward = leaves.filter { (_, out) -> out dot ahead >= straight }.ifEmpty {
                    leaves.filter { (edge, out) -> reference in facesOf[edge].orEmpty() && abs(out dot normal) <= within }
                }
                val next = onward.maxByOrNull { (_, out) -> out dot ahead }?.first ?: return found
                taken += next
                found += next
                on = next
                corner = if (next.startVertex === corner) next.endVertex else next.startVertex
            }
            closes = true
            return found
        }
        val ahead = walk(start.endVertex).reversed()
        return ahead + start + if (closes) emptyList() else walk(start.startVertex)
    }

    /**
     * Which way [edge] leaves [corner], one of its ends, as a unit vector: its curve's tangent there, turned the way the
     * edge runs from that end. The parameters alone do not say it: an arc of a circle may end past where the circle's
     * parameter starts again, as a file's rim in arcs does, so the way is checked against a point just along it.
     */
    private fun leaving(edge: Edge, corner: Vertex): Vec3 {
        val atStart = edge.startVertex === corner
        val way = edge.curve.derivative(if (atStart) edge.start else edge.end).normalized()
        val points = edge.samples(LEAVING_STEPS)
        val (end, next) = if (atStart) points[0] to points[1] else points[LEAVING_STEPS] to points[LEAVING_STEPS - 1]
        return if (way dot (next - end) < 0) -way else way
    }

    /** The unit normal of [face]'s surface at [point], on or near it. */
    private fun normalOf(face: Face, point: Vec3): Vec3 = face.surface.let { it.normal(it.parameters(point)) }.normalized()

    // How finely an edge is stepped along to tell which way it leaves a corner.
    private const val LEAVING_STEPS = 16
}
