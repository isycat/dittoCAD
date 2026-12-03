// It works out sizes where the first pick's solid stands and draws them where the pick is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnWith
import dittocad.viewport.placedBy
import dittocad.viewport.standingAt
import kotlin.math.acos

/**
 * What lies between two picks of different kinds, written in [notation]: an [Annotation.Angle] where they have an angle
 * between them, an [Annotation.Span] where they are one distance apart. A vertex and a face: the distance from the
 * point square to the face's surface. A vertex and an edge: the distance from the point square to the edge's curve. An
 * edge and a face: the distance between them where the edge keeps it all along, as one parallel to a flat face or
 * along a cylinder does; else, where the face is flat, the angle between them, a straight edge's with the face, or the
 * face's with the plane a round edge lies in. Nothing where none of those is. A distance is set off out of the part
 * where it can tell which way that is: over a flat face, outwards from the face's middle; from an edge, past its end, or
 * a round edge's outside; to an edge, past the end its foot is nearer.
 */
fun between(a: Pick, b: Pick, notation: Notation): List<Annotation> {
    val (one, other) = listOf(a, b).sortedBy(::rank)
    // Worked out where the first's volume stands, the vertex carried there from where it is drawn, and drawn where the
    // first is: no volume moved for it. A face and an edge are picked together only within one part, whose volumes
    // stand placed alike.
    val vertex = { key: dittocad.viewport.VertexKey -> one.standingAt(key.position) }
    return when {
        one is Pick.OnFace && other is Pick.OnVertex -> listOf(
            across(vertex(other.key), footOn(one.key.face.surface), notation) { foot -> outOf(one.key, foot) },
        )
        one is Pick.OnEdge && other is Pick.OnVertex -> {
            val edge = one.key.edge
            listOf(
                across(vertex(other.key), {
                    edge.curve.point(edge.curve.parameter(it))
                }, notation) { foot -> off(foot - edge.midpoint) },
            )
        }
        one is Pick.OnFace && other is Pick.OnEdge -> faceAndEdge(one.key, other.key.edge, notation)
        else -> emptyList()
    }.map { it.drawnWith(one) }
}

/** [point], where it is drawn, in the frame [this] pick's solid stands in; as it is for construction geometry. */
private fun Pick.standingAt(point: Vec3): Vec3 = when (this) {
    is Pick.OnFace -> key.standingAt(point)
    is Pick.OnEdge -> key.standingAt(point)
    is Pick.OnVertex -> key.standingAt(point)
    is Pick.OnDatum -> point
}

/** This size, worked out where [pick]'s solid stands, drawn where [pick] is; a vertex's or construction's as it is. */
private fun Annotation.drawnWith(pick: Pick): Annotation = when (pick) {
    is Pick.OnFace -> drawnWith(pick.key)
    is Pick.OnEdge -> drawnWith(pick.key)
    is Pick.OnVertex, is Pick.OnDatum -> this
}

/** Faces first, then edges, then vertices; construction geometry, which nothing is measured to yet, last. */
private fun rank(pick: Pick): Int = when (pick) {
    is Pick.OnFace -> 0
    is Pick.OnEdge -> 1
    is Pick.OnVertex -> 2
    is Pick.OnDatum -> LAST
}

private const val LAST = 3

/**
 * The distance from [point] across to the point [foot] gives, the nearest of what it is measured to, set off the way
 * [away] gives from that foot, or on its geometry where it gives none.
 */
private fun across(point: Vec3, foot: (Vec3) -> Vec3, notation: Notation, away: (Vec3) -> Vec3? = { null }): Annotation.Span {
    val to = foot(point)
    // Square to the line, where it has a length to be square to.
    val side = off(to - point)?.let { line -> away(to)?.let { it - line * (it dot line) } }
    return Annotation.Span(point, to, side?.let(::off), notation.length(point.distanceTo(to)))
}

/** Over [face], where it is flat, the way out of it from its middle through [at]; null where it is not flat. */
private fun outOf(face: FaceKey, at: Vec3): Vec3? {
    val plane = face.face.surface as? Plane ?: return null
    return (at - faceMiddle(face)).let { it - plane.frame.z * (it dot plane.frame.z) }
}

/** [direction] made a unit, or null where it is too short to have one. */
private fun off(direction: Vec3): Vec3? = direction.takeIf { it.length > PARALLEL }?.normalized()

/** The point of [surface] nearest the point given. */
private fun footOn(surface: Surface): (Vec3) -> Vec3 = { surface.point(surface.parameters(it)) }

private fun faceAndEdge(face: FaceKey, edge: Edge, notation: Notation): List<Annotation> {
    val surface = face.face.surface
    if (keepsDistance(edge, surface)) {
        // The same all along: from a straight edge's upper end, set off past it; from a round one's middle, outwards.
        val curve = edge.curve
        val (from, away) = if (curve is Line) {
            listOf(edge.startVertex.position, edge.endVertex.position).maxBy { it.z }.let { end -> end to off(end - edge.midpoint) }
        } else {
            edge.midpoint to (curve as? Circle)?.let { off(edge.midpoint - it.frame.origin) }
        }
        return listOf(across(from, footOn(surface), notation) { away })
    }
    val plane = surface as? Plane ?: return emptyList()
    return listOfNotNull(
        when (val curve = edge.curve) {
            is Line -> lineAndPlane(edge, curve, plane, faceMiddle(face), notation)
            is Circle -> planesRelation(Plane(curve.frame), curve.frame.origin, plane, faceMiddle(face), notation)
            else -> null
        },
    )
}

/**
 * Whether [edge] keeps one distance from [surface] all along it: told for a line, a circle or an ellipse from a plane,
 * a cylinder or a sphere, where the distance's square along the edge is a quadratic or a sum of sines and cosines of
 * up to twice the angle round, which is level wherever it is the same at more than four points of it; never otherwise.
 */
private fun keepsDistance(edge: Edge, surface: Surface): Boolean {
    if (edge.curve !is Line && edge.curve !is Circle && edge.curve !is Ellipse) return false
    if (surface !is Plane && surface !is Cylinder && surface !is Sphere) return false
    val distances = (0..EDGE_SAMPLES).map {
        surface.signedDistance(edge.curve.point(edge.start + (edge.end - edge.start) * it / EDGE_SAMPLES))
    }
    return distances.max() - distances.min() <= ALL_ALONG
}

/**
 * The angle between straight [edge], along [line], and [plane], which it is not parallel to: drawn where the line meets
 * the plane, from the line, towards the edge, round to where it leans over the plane, or where it stands square on
 * the plane, round to [middle], the face's middle.
 */
private fun lineAndPlane(edge: Edge, line: Line, plane: Plane, middle: Vec3, notation: Notation): Annotation? {
    val normal = plane.frame.z
    val direction = line.direction.normalized()
    val vertex = line.origin + direction * (-plane.signedDistance(line.origin) / (direction dot normal))
    val far = listOf(edge.startVertex.position, edge.endVertex.position).maxBy { it.distanceTo(vertex) }
    val along = if (((far - vertex) dot direction) < 0) -direction else direction
    fun flat(v: Vec3) = (v - normal * (v dot normal)).takeIf { it.length > PARALLEL }
    val over = (flat(along) ?: flat(middle - vertex) ?: plane.frame.x).normalized()
    val reach = measuresOf(edge).length * ARC_SHARE
    if (reach <= 0.0) return null
    return Annotation.Angle(vertex, along, over, reach, notation.angle(acos((along dot over).coerceIn(-1.0, 1.0))))
}

// An edge's distance from a face is checked at this many steps along it, six points apart even round a whole circle;
// one that varies less than this, in millimetres, is kept all along.
private const val EDGE_SAMPLES = 6
private const val ALL_ALONG = 1e-6

// Directions shorter than this are none; an angle's arc reaches this share of the edge's length.
private const val PARALLEL = 1e-9
private const val ARC_SHARE = 0.3
