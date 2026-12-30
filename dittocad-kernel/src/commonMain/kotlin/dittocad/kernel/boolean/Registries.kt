package dittocad.kernel.boolean

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Vertices unified by position: asking for a point within tolerance of a known vertex gives that vertex. They are kept
 * by the cell of a grid they lie in, and a point is looked for in its own cell and those beyond the sides it lies within
 * reach of, most often its own alone: [looked] counts the cells.
 */
internal class VertexTable(private val tolerance: Tolerance) {
    private class CellKey(var x: Long, var y: Long, var z: Long) {
        override fun equals(other: Any?): Boolean {
            if (other !is CellKey) return false
            return x == other.x && y == other.y && z == other.z
        }

        override fun hashCode(): Int {
            val factor = 31
            var h = x.hashCode()
            h = factor * h + y.hashCode()
            return factor * h + z.hashCode()
        }
    }

    private val cells = LinkedHashMap<CellKey, MutableList<Vertex>>()
    private val probe = CellKey(0L, 0L, 0L)
    private val cellSize = tolerance.linear * CELLS_PER_TOLERANCE

    /** How many cells have been looked in for a vertex: the work done with this. */
    var looked = 0L
        private set

    private fun lowCell(at: Double, reach: Double): Long {
        val place = at / cellSize
        val own = floor(place)
        val near = reach / cellSize + SLACK + abs(place) * ROUNDING
        return (if (place - own <= near) own - 1 else own).toLong()
    }

    private fun highCell(at: Double, reach: Double): Long {
        val place = at / cellSize
        val own = floor(place)
        val near = reach / cellSize + SLACK + abs(place) * ROUNDING
        return (if (own + 1 - place <= near) own + 1 else own).toLong()
    }

    /** The known vertex nearest [p] within [reach] of it, which is the tolerance or less: the first found of those as near. */
    fun find(p: Vec3, reach: Double = tolerance.linear): Vertex? {
        val lowX = lowCell(p.x, reach)
        val highX = highCell(p.x, reach)
        val lowY = lowCell(p.y, reach)
        val highY = highCell(p.y, reach)
        val lowZ = lowCell(p.z, reach)
        val highZ = highCell(p.z, reach)
        var best: Vertex? = null
        var bestDist = Double.POSITIVE_INFINITY
        for (x in lowX..highX) {
            probe.x = x
            for (y in lowY..highY) {
                probe.y = y
                for (z in lowZ..highZ) {
                    probe.z = z
                    looked++
                    val candidate = nearestInBucket(cells[probe] ?: continue, p, reach, bestDist) ?: continue
                    best = candidate
                    bestDist = distanceBetween(candidate.position, p)
                }
            }
        }
        return best
    }

    private fun nearestInBucket(bucket: List<Vertex>, p: Vec3, reach: Double, limit: Double): Vertex? {
        var best: Vertex? = null
        var bestDist = limit
        for (vertex in bucket) {
            val dist = distanceBetween(vertex.position, p)
            if (dist <= reach && dist < bestDist) {
                bestDist = dist
                best = vertex
            }
        }
        return best
    }

    private fun distanceBetween(a: Vec3, b: Vec3): Double {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** The known vertex at [p], or a new one there. */
    fun at(p: Vec3): Vertex = find(p) ?: Vertex(p).also(::add)

    /** Adds [vertex] unless one is already within [reach], and returns the one that stands for it. */
    fun unify(vertex: Vertex, reach: Double = tolerance.linear): Vertex = find(vertex.position, reach) ?: vertex.also(::add)

    private fun add(vertex: Vertex) {
        val p = vertex.position
        probe.x = floor(p.x / cellSize).toLong()
        probe.y = floor(p.y / cellSize).toLong()
        probe.z = floor(p.z / cellSize).toLong()
        val bucket = cells[probe] ?: ArrayList<Vertex>(2).also { cells[CellKey(probe.x, probe.y, probe.z)] = it }
        bucket.add(vertex)
    }

    private companion object {
        const val CELLS_PER_TOLERANCE = 4.0

        /** How much of a cell further than its reach a point is taken to be near a side of its cell. */
        const val SLACK = 1.0 / 64.0

        /** How far a place among the cells, a quotient of two doubles, may be out, as a share of itself: two roundings. */
        const val ROUNDING = 4.5e-16
    }
}

/**
 * Edges unified by their ends and course, so two descriptions of one piece of boundary become one edge. Two edges of
 * one solid are one only as nearly as [own] allows, the tolerance the work was asked at: a solid worked on more
 * coarsely, for the accuracy of its file, keeps the two sides of its thinnest face apart.
 */
internal class EdgeRegistry(
    private val tolerance: Tolerance,
    private val own: Tolerance,
    private val strays: Map<Edge, Double> = emptyMap(),
) {
    private class EdgeEnds(var a: Vertex, var b: Vertex) {
        override fun equals(other: Any?): Boolean {
            if (other !is EdgeEnds) return false
            val same = a == other.a && b == other.b
            val swapped = a == other.b && b == other.a
            return same || swapped
        }

        override fun hashCode(): Int = a.hashCode() + b.hashCode()
    }

    private val loose = LinkedHashMap<Edge, Double>()
    private val byEnds = LinkedHashMap<EdgeEnds, MutableList<Edge>>()
    private val solids = LinkedHashMap<Edge, Body>()
    private val missedBy = LinkedHashMap<Edge, Double>()
    private var probe: EdgeEnds? = null

    private fun lookup(start: Vertex, end: Vertex): MutableList<Edge>? {
        val key = probe?.also {
            it.a = start
            it.b = end
        } ?: EdgeEnds(start, end).also { probe = it }
        return byEnds[key]
    }

    // A circular rim crossing a plane twice has a chord and an arc even when a file's fit spans the gap.
    fun crossesRim(wall: Face, start: Vertex, end: Vertex): Boolean {
        val plane = wall.surface as? Plane ?: return false
        val edges = lookup(start, end) ?: return false
        return edges.any { crosses(it, plane) } &&
            insidePlane(plane, wall, start) &&
            insidePlane(plane, wall, end)
    }

    private fun insidePlane(plane: Plane, wall: Face, vertex: Vertex): Boolean =
        abs(plane.signedDistance(vertex.position)) <= own.linear && wall.locate(vertex.position, tolerance) == Containment.INSIDE

    private fun crosses(edge: Edge, plane: Plane): Boolean {
        val circle = edge.curve as? Circle ?: return false
        if (edge !in solids || edge in loose || missedOf(edge) > own.linear) return false
        val rise = plane.signedDistance(edge.midpoint)
        val centre = plane.signedDistance(circle.frame.origin)
        if (abs(rise) <= own.linear || abs(rise) > tolerance.linear) return false
        val swing = circle.radius * (circle.frame.z cross plane.frame.z).length
        return swing - abs(centre) > own.linear && swing + abs(centre) > tolerance.linear && rise * centre < 0.0
    }

    /**
     * The edge of [curve] from [start] at parameter [from] to [end] at [to], shared with any edge that runs alike. An
     * edge that is a piece of [solid]'s boundary says so. Where it is the whole of [whole], an edge of that solid, uncut
     * and between its own vertices, it is that very edge: what is worked out of an edge and of the faces it bounds, and
     * kept with them, then holds for the result.
     */
    fun obtain(
        curve: Curve,
        from: Double,
        to: Double,
        start: Vertex,
        end: Vertex,
        solid: Body? = null,
        whole: Edge? = null,
        within: Tolerance = tolerance,
    ): Edge {
        val same = whole?.takeIf { it.start == from && it.end == to && it.startVertex === start && it.endVertex === end }
        val candidate = same ?: Edge(curve, from, to, start, end)
        val existing = lookup(start, end)
        if (existing != null) {
            val missed = missed(candidate) + (whole?.let(strays::get) ?: 0.0)
            matchingEdge(existing, candidate, missed, solid, within)?.let { return it }
            existing.add(candidate)
        } else {
            byEnds[EdgeEnds(start, end)] = arrayListOf(candidate)
        }
        if (solid != null) solids[candidate] = solid
        whole?.let(strays::get)?.let { by -> loose[candidate] = by }
        return candidate
    }

    private fun matchingEdge(existing: List<Edge>, candidate: Edge, missed: Double, solid: Body?, within: Tolerance): Edge? {
        val midpoint = candidate.midpoint
        val quarter = candidate.curve.point(candidate.start + (candidate.end - candidate.start) * QUARTER)
        for (known in existing) {
            val beside = missed + missedOf(known) + (loose[known] ?: 0.0)
            val reach = (if (solid != null && solids[known] === solid) own.linear else within.linear) + beside
            if (known.distanceTo(midpoint) <= reach && known.distanceTo(quarter) <= reach) return known
        }
        return null
    }

    private fun missedOf(edge: Edge): Double = missedBy.getOrPut(edge) { missed(edge) }

    /**
     * How far [edge]'s curve ends from its vertices. Vertices are unified within tolerance, and nearer a corner a little
     * further, so the curve of an edge cut between them may run that far beside them: two courses that miss their common
     * ends by so much may lie that much further apart along the way and still be one. A piece of a file's loose edge, one
     * that strays off its faces ([strays]), is met as far off as it strays: a curve where one of those faces meets another
     * runs that far beside it, as a plane laid on a thread's top edge meets the thread's face half a micron either side.
     */
    private fun missed(edge: Edge) = maxOf(
        edge.curve.point(edge.start).distanceTo(edge.startVertex.position),
        edge.curve.point(edge.end).distanceTo(edge.endVertex.position),
    )

    private companion object {
        const val QUARTER = 0.25
    }
}
