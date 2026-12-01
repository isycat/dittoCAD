package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.numbers.Notation
import dittocad.numbers.coordinates
import dittocad.viewport.Annotation
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import dittocad.viewport.placedBy
import kotlin.math.PI
import kotlin.math.acos

/** What an edge measures: its [length] along it, and where it is round, its [radius] and the [sweep] of its arc, in radians. */
class EdgeMeasures(val length: Double, val radius: Double? = null, val sweep: Double? = null)

/** What [edge] measures: a line its length; a circle or an arc its radius, its sweep and its length round; any other curve its length. */
fun measuresOf(edge: Edge): EdgeMeasures = when (val curve = edge.curve) {
    is Line -> EdgeMeasures(edge.startVertex.position.distanceTo(edge.endVertex.position))
    is Circle -> {
        val sweep = if (edge.isClosed) FULL_TURN else edge.end - edge.start
        EdgeMeasures(curve.radius * sweep, curve.radius, sweep)
    }
    else -> EdgeMeasures(lengthAlong(edge))
}

/**
 * How two straight edges stand to each other: the [angle] between them, from 0 to a half turn, null where they are
 * parallel; and the shortest [distance] between their lines, with the [from] and [to] points it runs between.
 */
class EdgesRelation(val angle: Double?, val distance: Double, val from: Vec3, val to: Vec3)

/** Whether two edges' lines meet, as [EdgesRelation.distance] says: nearer than this, in millimetres. */
fun EdgesRelation.meets(): Boolean = distance <= MEETS

/**
 * How straight edges [a] and [b] stand to each other where they are drawn, each's volume carried by its placement
 * ([placedA], [placedB]; null where it is drawn where it stands); null where either is not straight.
 */
fun relationOf(a: Edge, b: Edge, placedA: Transform? = null, placedB: Transform? = null): EdgesRelation? {
    val one = (a.curve as? Line ?: return null).let { line ->
        placedA?.let { Line(it.point(line.origin), it.direction(line.direction)) }
            ?: line
    }
    val other = (b.curve as? Line ?: return null).let { line ->
        placedB?.let { Line(it.point(line.origin), it.direction(line.direction)) }
            ?: line
    }
    val (d1, d2) = one.direction.normalized() to other.direction.normalized()
    val square = d1 cross d2
    val middle = a.midpoint.let { placedA?.point(it) ?: it }
    if (square.length <= PARALLEL) {
        // From the first edge's middle, square across to the second's line.
        val foot = other.origin + d2 * ((middle - other.origin) dot d2)
        return EdgesRelation(null, middle.distanceTo(foot), middle, foot)
    }
    // The nearest points of the two lines.
    val between = other.origin - one.origin
    val n = square dot square
    val s = ((between cross d2) dot square) / n
    val t = ((between cross d1) dot square) / n
    val (p, q) = (one.origin + d1 * s) to (other.origin + d2 * t)
    return EdgesRelation(acos((d1 dot d2).coerceIn(-1.0, 1.0)), p.distanceTo(q), p, q)
}

/**
 * What picked edges show on the model, written in [notation]: one straight edge its length beside it, set off away
 * from the part between the faces it bounds; a circle its radius, square to the view from [facing], as an arc its
 * radius (owner report 485); any other curve its length at its middle. Two straight edges their angle, drawn as an arc where they
 * meet or nearest, and the distance between them where they do not meet. [facesOf] gives the faces an edge bounds.
 */
fun edgeSizes(edges: List<EdgeKey>, facesOf: (EdgeKey) -> List<FaceKey>, facing: Vec3, notation: Notation): List<Annotation> =
    edgeSizesFacing(edges, facesOf, notation)(facing)

/** [edgeSizes], worked out once: only a whole circle's radius, drawn square to the view, is drawn anew for each way it faces. */
internal fun edgeSizesFacing(
    edges: List<EdgeKey>,
    facesOf: (EdgeKey) -> List<FaceKey>,
    notation: Notation,
    // Where each body's edges are drawn from where its volume stands ([dittocad.viewport.placementOf]).
    placementOf: (String) -> Transform? = { null },
): (Vec3) -> List<Annotation> = when (edges.size) {
    1 -> {
        // Worked out where its volume stands, drawn where it is placed: the view's way looked along carried back there.
        val placement = placementOf(edges.single().body)
        val back = placement?.inverse()
        edgeSize(edges.single(), facesOf(edges.single()), notation).let { size ->
            { facing -> listOf(size(back?.direction(facing) ?: facing).placedBy(placement)) }
        }
    }
    2 -> edgesRelation(edges[0], edges[1], notation, placementOf).let { { _ -> it } }
    else -> { _ -> emptyList() }
}

private fun edgeSize(key: EdgeKey, faces: List<FaceKey>, notation: Notation): (Vec3) -> Annotation {
    val edge = key.edge
    val measures = measuresOf(edge)
    val size: Annotation = when (val curve = edge.curve) {
        is Line -> {
            val middle = edge.midpoint
            val out = faces.fold(Vec3.ZERO) { sum, face -> sum + face.face.normalAt(middle) }
            // Off the part, between the faces it bounds; square to the edge.
            val along = (edge.endVertex.position - edge.startVertex.position).normalized()
            val away = (out - along * (out dot along)).takeIf { it.length > PARALLEL }?.normalized()
            Annotation.Span(edge.startVertex.position, edge.endVertex.position, away, notation.length(measures.length))
        }
        is Circle -> if (edge.isClosed) {
            val text = "R ${notation.length(curve.radius)}"
            return { facing ->
                val sideways = (curve.frame.z cross facing).takeIf { it.length > PARALLEL } ?: curve.frame.x
                val rim = curve.frame.origin + sideways.normalized() * curve.radius
                Annotation.Radius(curve.frame.origin, rim, text, round = curve.frame.z)
            }
        } else {
            Annotation.Radius(curve.frame.origin, edge.midpoint, "R ${notation.length(curve.radius)}")
        }
        else -> Annotation.Note(edge.midpoint, notation.length(measures.length))
    }
    return { size }
}

private fun edgesRelation(first: EdgeKey, second: EdgeKey, notation: Notation, placementOf: (String) -> Transform?): List<Annotation> {
    val (a, b) = first.edge to second.edge
    val (placedA, placedB) = placementOf(first.body) to placementOf(second.body)
    val relation = relationOf(a, b, placedA, placedB) ?: return emptyList()
    val distance = relation.takeIf { !it.meets() }
        ?.let { Annotation.Span(it.from, it.to, null, notation.length(it.distance)) }
    val angle = relation.angle?.let { angle ->
        val vertex = relation.from

        // Each arm along its edge, where drawn, towards the edge's far side from where the lines come nearest.
        fun arm(edge: Edge, placed: Transform?): Vec3 {
            val direction = (edge.curve as Line).direction.normalized().let { placed?.direction(it) ?: it }
            val far = listOf(edge.startVertex.position, edge.endVertex.position).map {
                placed?.point(it) ?: it
            }.maxBy { it.distanceTo(vertex) }
            return if (((far - vertex) dot direction) < 0) -direction else direction
        }
        val (from, to) = arm(a, placedA) to arm(b, placedB)
        val reach = minOf(a, b, compareBy { measuresOf(it).length }).let { measuresOf(it).length } * ARC_SHARE
        Annotation.Angle(vertex, from, to, reach, notation.angle(acos((from dot to).coerceIn(-1.0, 1.0))))
            .takeIf { angle > 0.0 && reach > 0.0 }
    }
    return listOfNotNull(angle, distance)
}

/**
 * What picked vertices show on the model, written in [notation]: one vertex where it is, as x, y and z; two the
 * distance between them.
 */
fun vertexSizes(vertices: List<VertexKey>, notation: Notation, placementOf: (String) -> Transform? = { null }): List<Annotation> {
    // Each where it is drawn, its volume read through its placement.
    val at = { key: VertexKey -> key.vertex.position.let { point -> placementOf(key.body)?.point(point) ?: point } }
    return vertexSizesAt(vertices.map(at), notation)
}

private fun vertexSizesAt(points: List<Vec3>, notation: Notation): List<Annotation> = when (points.size) {
    1 -> points.single().let { at ->
        listOf(Annotation.Note(at, "(${notation.coordinates(at.x, at.y, at.z)})", beside = true))
    }
    2 -> points.let { (a, b) -> listOf(Annotation.Span(a, b, null, notation.length(a.distanceTo(b)))) }
    else -> emptyList()
}

/** The length of [edge] along its curve, by Simpson's rule over its speed in [SIMPSON_STEPS] steps. */
private fun lengthAlong(edge: Edge): Double {
    val steps = SIMPSON_STEPS
    val h = (edge.end - edge.start) / steps
    val speeds = (0..steps).map { edge.curve.derivative(edge.start + h * it).length }
    val weighted = speeds.mapIndexed { i, speed ->
        speed * when (i) {
            0, steps -> 1.0
            else -> if (i % 2 == 1) SIMPSON_ODD else SIMPSON_EVEN
        }
    }
    return weighted.sum() * h / SIMPSON_DIVISOR
}

private const val FULL_TURN = 2 * PI

// Lines whose directions' cross product is this short are parallel; lines this near, in millimetres, meet.
private const val PARALLEL = 1e-9
private const val MEETS = 1e-6

// An angle's arc reaches this share of the shorter edge's length from where the edges meet.
private const val ARC_SHARE = 0.3

// Simpson's rule: an even number of steps, and its weights.
private const val SIMPSON_STEPS = 512
private const val SIMPSON_ODD = 4.0
private const val SIMPSON_EVEN = 2.0
private const val SIMPSON_DIVISOR = 3.0
