package dittocad.kernel.topology

import dittocad.kernel.geometry.endTangent
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Work done walking edge chains: counted, never timed. */
internal object EdgeChainsWork {
    @Volatile
    var edgesVisited = 0L
        internal set
}

/**
 * Chains of linked edges on a body: what a double click on an edge selects, and what a blend that
 * holds such a chain blends of the body as the features before it leave it, so a feature put before the blend, as a
 * corner round, adds the edges it makes to the chain as picking it then would have (report 642).
 */
object EdgeChains {
    /** How far, 10°, an edge may turn from the last and still carry on smoothly from it, as the pieces of a circle do. */
    const val SMOOTH_LIMIT = PI / 18

    /** How far, 30°, an edge may leave the reference plane and the chain still run on through it. */
    const val CHAIN_LIMIT = PI / 6

    /**
     * The chain of [body]'s edges that [start] is in, using the body's own edge and vertex lookups so work scales with
     * the chain alone rather than with every face of the body.
     */
    fun chainOf(body: Body, start: Edge, reference: Face, limit: Double = CHAIN_LIMIT, smooth: Double = SMOOTH_LIMIT): List<Edge> {
        if (start.isClosed) return listOf(start)
        return walkChain(
            start = start,
            reference = reference,
            limits = limit to smooth,
            facesOn = body::facesOn,
            atCorner = { corner ->
                body.edgesAround(corner).filter { edge -> !edge.isClosed && hasTwoDistinctFaces(body.facesOn(edge)) }
            },
        )
    }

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
        val facesOf = LinkedHashMap<Edge, MutableList<Face>>()
        for (face in faces) {
            for (edge in face.edges) facesOf.getOrPut(edge) { ArrayList() } += face
        }
        val atCorner = LinkedHashMap<Vertex, MutableList<Edge>>()
        for ((edge, users) in facesOf) {
            if (!edge.isClosed && hasTwoDistinctFaces(users)) {
                atCorner.getOrPut(edge.startVertex) { ArrayList() } += edge
                atCorner.getOrPut(edge.endVertex) { ArrayList() } += edge
            }
        }
        return walkChain(
            start = start,
            reference = reference,
            limits = limit to smooth,
            facesOn = { facesOf[it].orEmpty() },
            atCorner = { atCorner[it].orEmpty() },
        )
    }

    private fun hasTwoDistinctFaces(users: List<Face>): Boolean {
        if (users.size < 2) return false
        val first = users[0]
        return users.any { it !== first }
    }

    private fun walkChain(
        start: Edge,
        reference: Face,
        limits: Pair<Double, Double>,
        facesOn: (Edge) -> List<Face>,
        atCorner: (Vertex) -> List<Edge>,
    ): List<Edge> {
        val within = sin(limits.first)
        val straight = cos(limits.second)
        val taken = linkedSetOf(start)
        var closes = false

        fun walk(from: Vertex): List<Edge> {
            val found = ArrayList<Edge>()
            var on = start
            var corner = from
            // Back at the start's other end, the chain has closed.
            val closed = if (from === start.endVertex) start.startVertex else start.endVertex
            while (corner !== closed) {
                val ahead = -leaving(on, corner)
                val normal = normalOf(reference, corner.position)
                val candidates = atCorner(corner)
                EdgeChainsWork.edgesVisited += candidates.size
                val leaves = candidates.filter { it !in taken }.map { it to leaving(it, corner) }
                val onward = leaves.filter { (_, out) -> out dot ahead >= straight }.ifEmpty {
                    leaves.filter { (edge, out) -> reference in facesOn(edge) && abs(out dot normal) <= within }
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
        val way = edge.curve.endTangent(if (atStart) edge.start else edge.end)
        val points = edge.samples(LEAVING_STEPS)
        val (end, next) = if (atStart) points[0] to points[1] else points[LEAVING_STEPS] to points[LEAVING_STEPS - 1]
        return if (way dot (next - end) < 0) -way else way
    }

    /** The unit normal of [face]'s surface at [point], on or near it. */
    private fun normalOf(face: Face, point: Vec3): Vec3 = face.surface.let { it.normal(it.parameters(point)) }.normalized()

    // How finely an edge is stepped along to tell which way it leaves a corner.
    private const val LEAVING_STEPS = 16
}
