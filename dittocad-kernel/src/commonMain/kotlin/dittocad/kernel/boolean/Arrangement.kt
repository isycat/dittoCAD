package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * Imprints two solids on each other: every edge split where the other solid's boundary crosses it, and every face given
 * the curves along which the other solid's faces cross it. Intersections are found in order of dimension (vertex on
 * vertex, vertex on edge, edge through face, face through face), and every point found is unified within tolerance with
 * those found before, so one crossing found from several faces is one vertex.
 */
internal class Arrangement(private val target: Body, private val tool: Body, private val tolerance: Tolerance) {
    private val vertices = VertexTable(tolerance)
    private val canonical = HashMap<Vertex, Vertex>()
    private val splits = HashMap<Edge, MutableMap<Vertex, Double>>()
    private val registry = EdgeRegistry(tolerance)
    private val pieces = HashMap<Edge, List<Coedge>>()
    private val cuts = HashMap<Face, MutableSet<Edge>>()
    private val cutters = HashMap<Pair<Face, Edge>, MutableSet<FaceName>>()

    fun build(): Arrangement {
        for (vertex in target.vertices + tool.vertices) canonical[vertex] = vertices.unify(vertex)
        splitAtVertices(target, tool)
        splitAtVertices(tool, target)
        crossEdgesWithFaces(target, tool)
        crossEdgesWithFaces(tool, target)
        for (edge in target.edges + tool.edges) pieces[edge] = cutIntoPieces(edge)
        for (face in target.faces) {
            for (other in tool.faces) {
                if (face.bounds.overlaps(other.bounds, tolerance.linear)) imprint(face, other)
            }
        }
        return this
    }

    /** The faces [face] falls into once cut by the other solid's boundary. */
    fun split(face: Face): List<Face> {
        val boundary = face.loops.flatMap { loop -> loop.coedges.flatMap(::piecesOf) }
        val interior = cuts[face].orEmpty()
        val regions = RegionTracer(face.surface, face.forward, tolerance).trace(boundary, interior)
        if (regions.size ==
            1
        ) {
            return listOf(Face(face.surface, face.forward, regions.single(), face.name, face.origins))
        }
        val named = regions.map { loops ->
            val bounding = loops.flatMap { loop -> loop.coedges.flatMap { cutters[face to it.edge].orEmpty() } }
                .distinct()
                .sorted()
                .joinToString(",", "[", "]")
            Face(face.surface, face.forward, loops, FaceName("${face.name}~$bounding"), face.origins)
        }
        return disambiguated(named)
    }

    private fun piecesOf(coedge: Coedge): List<Coedge> {
        val along = pieces.getValue(coedge.edge)
        return if (coedge.forward) along else along.asReversed().map(Coedge::reversed)
    }

    private fun canonicalOf(vertex: Vertex): Vertex = canonical.getValue(vertex)

    private fun addSplit(edge: Edge, vertex: Vertex) {
        if (vertex === canonicalOf(edge.startVertex) || vertex === canonicalOf(edge.endVertex)) return
        val t = edge.parameterOf(vertex.position)
        if (edge.curve.point(t).distanceTo(vertex.position) > tolerance.linear) return
        splits.getOrPut(edge) { HashMap() }[vertex] = t
    }

    private fun splitAtVertices(edges: Body, points: Body) {
        for (edge in edges.edges) {
            for (vertex in points.vertices) {
                val unified = canonicalOf(vertex)
                if (edge.bounds.contains(unified.position, tolerance.linear)) addSplit(edge, unified)
            }
        }
    }

    private fun crossEdgesWithFaces(edges: Body, faces: Body) {
        for (edge in edges.edges) {
            for (face in faces.faces) {
                if (edge.bounds.overlaps(face.bounds, tolerance.linear)) crossEdgeWithFace(edge, face)
            }
        }
    }

    private fun crossEdgeWithFace(edge: Edge, face: Face) {
        val contact = curveSurfaceContact(edge.curve, edge.start, edge.end, face.surface, tolerance)
        for (t in contact.parameters) {
            val point = edge.curve.point(t)
            val where = face.locate(point, tolerance)
            if (where == Containment.OUTSIDE) continue
            val vertex = vertices.at(point)
            addSplit(edge, vertex)
            if (where == Containment.BOUNDARY) {
                face.edges.filter { it.distanceTo(point) <= tolerance.linear }.forEach { addSplit(it, vertex) }
            }
        }
    }

    private fun cutIntoPieces(edge: Edge): List<Coedge> {
        val stops = listOf(edge.start to canonicalOf(edge.startVertex)) +
            splits[edge].orEmpty().entries.map { it.value to it.key }.sortedBy { it.first } +
            (edge.end to canonicalOf(edge.endVertex))
        return (0 until stops.size - 1).map { index ->
            val (from, start) = stops[index]
            val (to, end) = stops[index + 1]
            val piece = registry.obtain(edge.curve, from, to, start, end)
            Coedge(piece, runsAlike(piece, edge, (from + to) / 2, start))
        }
    }

    /** Whether [piece] runs the way [edge] does at its parameter [t]. */
    private fun runsAlike(piece: Edge, edge: Edge, t: Double, start: Vertex): Boolean {
        if (!piece.isClosed && piece.startVertex !== piece.endVertex) return piece.startVertex === start
        val point = edge.curve.point(t)
        return piece.curve.derivative(piece.parameterOf(point)) dot edge.curve.derivative(t) > 0.0
    }

    private fun vertexSet(face: Face): List<Vertex> = face.edges.flatMap { edge ->
        pieces.getValue(edge).flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }
    }.distinct()

    private fun imprint(face: Face, other: Face) {
        if (coincident(face, other, tolerance)) {
            imprintOverlap(face, other)
            imprintOverlap(other, face)
            return
        }
        when (val meeting = intersect(face.surface, other.surface, tolerance)) {
            SurfaceIntersection.Coincident -> {
                imprintOverlap(face, other)
                imprintOverlap(other, face)
            }

            is SurfaceIntersection.Unsupported -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                meeting.reason,
                at = listOf(face.bounds.center, other.bounds.center),
                faces = listOf(face.name, other.name),
                remedy = "keep the two faces apart, or wait for general surface intersection",
            )

            is SurfaceIntersection.Curves -> meeting.curves.forEach { section(it, face, other) }
        }
    }

    /** Edges of [other] that lie inside [face], where the two faces share a surface. */
    private fun imprintOverlap(face: Face, other: Face) {
        for (edge in other.edges.flatMap { pieces.getValue(it) }.map(Coedge::edge)) {
            if (face.locate(edge.midpoint, tolerance) == Containment.INSIDE) addCut(face, edge, other.name)
        }
    }

    private fun section(curve: Curve, face: Face, other: Face) {
        val stops = (vertexSet(face) + vertexSet(other)).distinct().mapNotNull { vertex ->
            val t = curve.parameter(vertex.position)
            if (curve.point(t).distanceTo(vertex.position) <= tolerance.linear) t to vertex else null
        }.sortedBy { it.first }
        val period = curve.period
        when {
            period == null -> stops.zipWithNext().forEach { (from, to) -> span(curve, from, to, face, other) }
            stops.isEmpty() -> closedSection(curve, face, other)
            else -> {
                stops.zipWithNext().forEach { (from, to) -> span(curve, from, to, face, other) }
                span(curve, stops.last(), stops.first().first + period to stops.first().second, face, other)
            }
        }
    }

    /** A closed section curve that meets neither face's boundary lies wholly inside both faces or outside one. */
    private fun closedSection(curve: Curve, face: Face, other: Face) {
        val probe = curve.point(0.0)
        val inFace = face.locate(probe, tolerance)
        val inOther = other.locate(probe, tolerance)
        if (inFace != Containment.INSIDE || inOther != Containment.INSIDE) return
        val vertex = vertices.at(probe)
        val edge = registry.obtain(curve, 0.0, TWO_PI, vertex, vertex)
        addCut(face, edge, other.name)
        addCut(other, edge, face.name)
    }

    private fun span(curve: Curve, from: Pair<Double, Vertex>, to: Pair<Double, Vertex>, face: Face, other: Face) {
        val (t0, v0) = from
        val (t1, v1) = to
        val midpoint = curve.point((t0 + t1) / 2)
        val inFace = face.locate(midpoint, tolerance)
        val inOther = other.locate(midpoint, tolerance)
        if (inFace == Containment.OUTSIDE || inOther == Containment.OUTSIDE) return
        val edge = registry.obtain(curve, t0, t1, v0, v1)
        if (inFace == Containment.INSIDE) addCut(face, edge, other.name)
        if (inOther == Containment.INSIDE) addCut(other, edge, face.name)
    }

    private fun addCut(face: Face, edge: Edge, by: FaceName) {
        cuts.getOrPut(face) { HashSet() } += edge
        cutters.getOrPut(face to edge) { HashSet() } += by
    }
}

/** Whether two faces lie on one surface over both their extents. */
internal fun coincident(a: Face, b: Face, tolerance: Tolerance): Boolean {
    val at = a.edges.first().startVertex.position
    if (!a.surface.coincidesWith(b.surface, tolerance, at)) return false
    val aPoints = a.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
    val bPoints = b.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
    return aPoints.all { abs(b.surface.signedDistance(it)) <= tolerance.linear } &&
        bPoints.all { abs(a.surface.signedDistance(it)) <= tolerance.linear }
}

/** Gives faces that would share a name an index, ordered by position so the same model numbers them the same way. */
private fun disambiguated(faces: List<Face>): List<Face> = faces.groupBy { it.name }.flatMap { (name, same) ->
    if (same.size == 1) {
        same
    } else {
        same.sortedWith(compareBy({ it.bounds.min.x }, { it.bounds.min.y }, { it.bounds.min.z }))
            .mapIndexed { index, face ->
                Face(face.surface, face.forward, face.loops, FaceName("$name#$index"), face.origins)
            }
    }
}
