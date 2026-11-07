package dittocad.kernel.boolean

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.floor

/** Vertices unified by position: asking for a point within tolerance of a known vertex gives that vertex. */
internal class VertexTable(private val tolerance: Tolerance) {
    private val cells = HashMap<Triple<Long, Long, Long>, MutableList<Vertex>>()
    private val cellSize = tolerance.linear * CELLS_PER_TOLERANCE

    private fun cellOf(p: Vec3) =
        Triple(floor(p.x / cellSize).toLong(), floor(p.y / cellSize).toLong(), floor(p.z / cellSize).toLong())

    fun find(p: Vec3): Vertex? {
        val (x, y, z) = cellOf(p)
        return NEIGHBOURS.asSequence()
            .flatMap { (dx, dy, dz) -> cells[Triple(x + dx, y + dy, z + dz)].orEmpty() }
            .filter { it.position.distanceTo(p) <= tolerance.linear }
            .minByOrNull { it.position.distanceTo(p) }
    }

    /** The known vertex at [p], or a new one there. */
    fun at(p: Vec3): Vertex = find(p) ?: Vertex(p).also(::add)

    /** Adds [vertex] unless one is already within tolerance, and returns the one that stands for it. */
    fun unify(vertex: Vertex): Vertex = find(vertex.position) ?: vertex.also(::add)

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

/** Edges unified by their ends and course, so two descriptions of one piece of boundary become one edge. */
internal class EdgeRegistry(private val tolerance: Tolerance) {
    private val byEnds = HashMap<Set<Vertex>, MutableList<Edge>>()

    /** The edge of [curve] from [start] at parameter [from] to [end] at [to], shared with any edge that runs alike. */
    fun obtain(curve: Curve, from: Double, to: Double, start: Vertex, end: Vertex): Edge {
        val candidate = Edge(curve, from, to, start, end)
        val bucket = byEnds.getOrPut(setOf(start, end)) { ArrayList() }
        val midpoint = candidate.midpoint
        val quarter = curve.point(from + (to - from) * QUARTER)
        return bucket.firstOrNull { known ->
            known.distanceTo(midpoint) <= tolerance.linear && known.distanceTo(quarter) <= tolerance.linear
        } ?: candidate.also { bucket += it }
    }

    private companion object {
        const val QUARTER = 0.25
    }
}
