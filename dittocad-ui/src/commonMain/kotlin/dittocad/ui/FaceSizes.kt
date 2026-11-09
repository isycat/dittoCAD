package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey

/** Which sizes a picked face shows where no definition drives them: how far it reaches overall, or each edge's own. */
enum class FaceSizes { OVERALL, EVERY_EDGE }

/**
 * A flat face's overall sizes: how far its outline reaches along its longest straight edge and square to it, exactly,
 * arcs included; each on the side of the rectangle round it whose line [over] ranks best, then the higher on the
 * screen, [up], set off outwards in its plane. Null for a face that is not flat.
 */
fun overallSizes(key: FaceKey, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation>? {
    val face = key.face
    val plane = face.surface as? Plane ?: return null
    val normal = plane.frame.z
    val u = face.edges.filter { it.curve is Line }.maxByOrNull { it.startVertex.position.distanceTo(it.endVertex.position) }
        ?.let { (it.endVertex.position - it.startVertex.position).normalized() } ?: plane.frame.x
    val v = (normal cross u).normalized()
    val points = face.edges.flatMap { edge ->
        val extremes = listOf(u, v).flatMap { edge.withinSpan(edge.curve.extremes(it)) }.map(edge.curve::point)
        listOf(edge.startVertex.position, edge.endVertex.position) + extremes
    }
    val (u0, u1) = points.minOf { it dot u } to points.maxOf { it dot u }
    val (v0, v1) = points.minOf { it dot v } to points.maxOf { it dot v }
    val level = normal * (points.first() dot normal)
    fun at(a: Double, b: Double) = level + u * a + v * b
    fun best(options: List<Annotation.Span>): Annotation = options.maxBy { span ->
        val away = checkNotNull(span.away)
        val beyond = (span.from + span.to) * HALF + away * (span.from.distanceTo(span.to) * BEYOND_SHARE)
        over(beyond).rank * OVER_WEIGHT + (away dot up)
    }
    val along = notation.length(u1 - u0)
    val across = notation.length(v1 - v0)
    return listOf(
        best(listOf(Annotation.Span(at(u0, v1), at(u1, v1), v, along), Annotation.Span(at(u0, v0), at(u1, v0), -v, along))),
        best(listOf(Annotation.Span(at(u0, v0), at(u0, v1), -u, across), Annotation.Span(at(u1, v0), at(u1, v1), u, across))),
    )
}

private const val HALF = 0.5
