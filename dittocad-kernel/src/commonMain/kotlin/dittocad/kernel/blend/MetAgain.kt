package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * How far along the circle of [edge], carried on past [end], it comes to a face of [body] again, where that is within
 * [size]: across a groove from the land the edge lies on stands the next land, and a cut carried on round the circle
 * by the blend's size would take of it. The straight way on from a convex circle always lies outside; the circle
 * itself may not. Null where it meets none that near, or the edge is no circle's.
 */
internal fun metAgain(body: Body, edge: Edge, end: Vertex, size: Double, tolerance: Tolerance): Double? {
    val circle = edge.curve as? Circle ?: return null
    val at = if (end === edge.endVertex) edge.end else edge.start
    val run = size / circle.radius
    val (low, high) = if (end === edge.endVertex) at to at + run else at - run to at
    val way = if (end === edge.endVertex) 1.0 else -1.0
    // In or out of the body, the circle stays so between the places it crosses the surfaces of the faces near it.
    val crossed = body.faces.filter { it.bounds.grown(size).contains(end.position) }.flatMap { face ->
        curveSurfaceContact(circle, low, high, face.surface, tolerance).parameters.map { abs(it - at) * circle.radius }
    }.filter { it > tolerance.linear && it < size }.sorted()
    return (listOf(0.0) + crossed + size).zipWithNext().firstOrNull { (from, to) ->
        body.locate(circle.point(at + way * (from + to) / 2 / circle.radius), tolerance) != Containment.OUTSIDE
    }?.first
}
