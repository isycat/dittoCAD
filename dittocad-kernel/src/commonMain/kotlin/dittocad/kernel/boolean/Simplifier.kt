package dittocad.kernel.boolean

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * Removes boundary that separates nothing: an edge between two faces on one surface facing one way merges the faces,
 * and a vertex where two edges of one curve meet joins the edges. Merged faces keep every name they answered to.
 */
internal class Simplifier(private val tolerance: Tolerance) {
    fun run(faces: List<Face>): List<Face> = joinEdges(mergeFaces(faces))

    private fun mergeFaces(faces: List<Face>): List<Face> {
        val groups = UnionFind(faces.size)
        val index = faces.withIndex().associate { (i, face) -> face to i }
        for ((edge, users) in usesOf(faces)) {
            if (users.size != 2) continue
            val (a, b) = users.map { it.first }
            if (a !== b && sameSide(a, b, edge)) groups.union(index.getValue(a), index.getValue(b))
        }
        return faces.indices.groupBy(groups::find).values.flatMap { members -> merged(members.map(faces::get)) }
    }

    private fun sameSide(a: Face, b: Face, edge: Edge): Boolean =
        coincident(a, b, tolerance) && (a.normalAt(edge.midpoint) dot b.normalAt(edge.midpoint)) > 0.0

    private fun merged(group: List<Face>): List<Face> {
        val uses = group.flatMap { face -> face.loops.flatMap(Loop::coedges) }
        val count = uses.groupingBy(Coedge::edge).eachCount()
        if (group.size == 1 && count.values.all { it == 1 }) return group
        val boundary = uses.filter { count.getValue(it.edge) == 1 }
        val first = group.minBy { it.name }
        val regions = RegionTracer(first.surface, first.forward, tolerance).trace(boundary, emptyList())
        val origins = group.flatMap(Face::origins).toSet()
        return regions.mapIndexed { i, loops ->
            val name = if (regions.size == 1) first.name else FaceName("${first.name}#$i")
            Face(first.surface, first.forward, loops, name, origins + name)
        }
    }

    private fun joinEdges(faces: List<Face>): List<Face> {
        var current = faces
        while (true) {
            current = joinOnce(current) ?: return current
        }
    }

    /** Joins the edges at one vertex where two edges of one curve meet, or returns null when there is none. */
    private fun joinOnce(faces: List<Face>): List<Face>? {
        val uses = usesOf(faces)
        val edgesAt = HashMap<Vertex, MutableSet<Edge>>()
        for (edge in uses.keys) {
            edgesAt.getOrPut(edge.startVertex) { LinkedHashSet() } += edge
            edgesAt.getOrPut(edge.endVertex) { LinkedHashSet() } += edge
        }
        val vertex = edgesAt.entries.firstOrNull { (_, edges) -> joinable(edges, uses) }?.key ?: return null
        return replaceThrough(faces, vertex)
    }

    private fun joinable(edges: Set<Edge>, uses: Map<Edge, List<Pair<Face, Coedge>>>): Boolean {
        if (edges.size != 2) return false
        val (a, b) = edges.toList()
        return !a.isClosed &&
            !b.isClosed &&
            a.curve.coincidesWith(b.curve, tolerance) &&
            uses.getValue(a).map { it.first }.toSet() == uses.getValue(b).map { it.first }.toSet()
    }

    private fun replaceThrough(faces: List<Face>, vertex: Vertex): List<Face> {
        var joined: Edge? = null
        return faces.map { face ->
            val loops = face.loops.map { loop ->
                val coedges = loop.coedges
                val at = coedges.indexOfFirst { it.endVertex === vertex }
                if (at < 0) return@map loop
                val first = coedges[at]
                val second = coedges[(at + 1) % coedges.size]
                val edge = joined ?: joinedEdge(first, second).also { joined = it }
                val alongEdge = travel(first) dot edge.curve.derivative(edge.parameterOf(first.startVertex.position))
                val use = Coedge(edge, alongEdge > 0.0)
                val rest = (coedges.indices).filter { it != at && it != (at + 1) % coedges.size }
                val start = (at + 2) % coedges.size
                val ordered =
                    listOf(use) + rest.sortedBy { (it - start + coedges.size) % coedges.size }.map(coedges::get)
                Loop(ordered)
            }
            Face(face.surface, face.forward, loops, face.name, face.origins)
        }
    }

    /** One edge running from where [first] starts to where [second] ends, along [first]. */
    private fun joinedEdge(first: Coedge, second: Coedge): Edge {
        val start = first.startVertex
        val end = second.endVertex
        val curve = first.edge.curve
        if (curve is Line) {
            val direction = (end.position - start.position).normalized()
            return Edge(Line(start.position, direction), 0.0, start.position.distanceTo(end.position), start, end)
        }
        val a = curve.parameter(start.position)
        val m = curve.parameter(second.startVertex.position)
        val b = curve.parameter(end.position)
        val closed = start === end
        return if (first.forward) {
            val span = if (closed) TWO_PI else positiveTurn(m - a) + positiveTurn(b - m)
            Edge(curve, a, a + span, start, if (closed) start else end)
        } else {
            val span = if (closed) TWO_PI else positiveTurn(m - b) + positiveTurn(a - m)
            Edge(curve, b, b + span, if (closed) start else end, start)
        }
    }

    /** The direction [use] sets out in from its start. */
    private fun travel(use: Coedge) =
        if (use.forward) use.edge.curve.derivative(use.edge.start) else -use.edge.curve.derivative(use.edge.end)

    private fun positiveTurn(angle: Double): Double {
        val turn = wrapped(angle, 0.0, TWO_PI)
        return if (turn == 0.0) TWO_PI else turn
    }
}

internal fun usesOf(faces: List<Face>): Map<Edge, List<Pair<Face, Coedge>>> {
    val uses = LinkedHashMap<Edge, MutableList<Pair<Face, Coedge>>>()
    for (face in faces) {
        for (loop in face.loops) loop.coedges.forEach { uses.getOrPut(it.edge) { ArrayList() } += face to it }
    }
    return uses
}

internal class UnionFind(size: Int) {
    private val parent = IntArray(size) { it }

    fun find(i: Int): Int {
        var root = i
        while (parent[root] != root) root = parent[root]
        var node = i
        while (parent[node] != root) {
            val next = parent[node]
            parent[node] = root
            node = next
        }
        return root
    }

    fun union(a: Int, b: Int) {
        parent[find(a)] = find(b)
    }
}
