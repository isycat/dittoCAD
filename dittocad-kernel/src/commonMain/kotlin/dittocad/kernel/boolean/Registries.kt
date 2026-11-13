package dittocad.kernel.boolean

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.floor

/** Vertices unified by position: asking for a point within tolerance of a known vertex gives that vertex. */
internal class VertexTable(private val tolerance: Tolerance) {
    private val cells = HashMap<Triple<Long, Long, Long>, MutableList<Vertex>>()
    private val cellSize = tolerance.linear * CELLS_PER_TOLERANCE

    private fun cellOf(p: Vec3) = Triple(floor(p.x / cellSize).toLong(), floor(p.y / cellSize).toLong(), floor(p.z / cellSize).toLong())

    /** The known vertex nearest [p] within [reach] of it, which is the tolerance or less. */
    fun find(p: Vec3, reach: Double = tolerance.linear): Vertex? {
        val (x, y, z) = cellOf(p)
        return NEIGHBOURS.asSequence()
            .flatMap { (dx, dy, dz) -> cells[Triple(x + dx, y + dy, z + dz)].orEmpty() }
            .filter { it.position.distanceTo(p) <= reach }
            .minByOrNull { it.position.distanceTo(p) }
    }

    /** The known vertex at [p], or a new one there. */
    fun at(p: Vec3): Vertex = find(p) ?: Vertex(p).also(::add)

    /** Adds [vertex] unless one is already within [reach], and returns the one that stands for it. */
    fun unify(vertex: Vertex, reach: Double = tolerance.linear): Vertex = find(vertex.position, reach) ?: vertex.also(::add)

    private fun add(vertex: Vertex) {
        cells.getOrPut(cellOf(vertex.position)) { ArrayList() } += vertex
    }

    private companion object {
        const val CELLS_PER_TOLERANCE = 4.0
        val NEIGHBOURS = (-1L..1L).flatMap { dx ->
            (-1L..1L).flatMap { dy -> (-1L..1L).map { dz -> Triple(dx, dy, dz) } }
        }
    }
}

/**
 * Edges unified by their ends and course, so two descriptions of one piece of boundary become one edge. Two edges of
 * one solid are one only as nearly as [own] allows, the tolerance the work was asked at: a solid worked on more
 * coarsely, for the accuracy of its file, keeps the two sides of its thinnest face apart.
 */
internal class EdgeRegistry(private val tolerance: Tolerance, private val own: Tolerance) {
    private val byEnds = HashMap<Set<Vertex>, MutableList<Edge>>()
    private val solids = HashMap<Edge, Body>()

    /**
     * The edge of [curve] from [start] at parameter [from] to [end] at [to], shared with any edge that runs alike. An
     * edge that is a piece of [solid]'s boundary says so. Where it is the whole of [whole], an edge of that solid, uncut
     * and between its own vertices, it is that very edge: what is worked out of an edge and of the faces it bounds, and
     * kept with them, then holds for the result.
     */
    fun obtain(curve: Curve, from: Double, to: Double, start: Vertex, end: Vertex, solid: Body? = null, whole: Edge? = null): Edge {
        val same = whole?.takeIf { it.start == from && it.end == to && it.startVertex === start && it.endVertex === end }
        val candidate = same ?: Edge(curve, from, to, start, end)
        val bucket = byEnds.getOrPut(setOf(start, end)) { ArrayList() }
        val midpoint = candidate.midpoint
        val quarter = curve.point(from + (to - from) * QUARTER)
        return bucket.firstOrNull { known ->
            val reach = if (solid != null && solids[known] === solid) own.linear else tolerance.linear
            known.distanceTo(midpoint) <= reach && known.distanceTo(quarter) <= reach
        } ?: candidate.also {
            bucket += it
            if (solid != null) solids[it] = solid
        }
    }

    private companion object {
        const val QUARTER = 0.25
    }
}
