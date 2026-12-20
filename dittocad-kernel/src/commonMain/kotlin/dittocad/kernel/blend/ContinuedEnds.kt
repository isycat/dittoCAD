package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody

internal fun Outcome<Body>.retryAtEnds(body: Body, edges: List<Edge>, radius: Double, blend: (Body) -> Body): Body {
    if (this !is Outcome.Failed || failure.trace != null) return orFail()
    val retry = outcomeOf { body.continuedEnds(edges, radius)?.let(blend) }
    if (retry is Outcome.Failed && retry.failure.trace != null) throw FailureException(retry.failure)
    return retry.orNull() ?: orFail()
}

internal fun Body.continuedEnds(edges: List<Edge>, radius: Double): Body? {
    val supports = edges.flatMapTo(mutableSetOf(), ::facesOn)
    val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount().filterValues { it == 1 }
    val adjoining = ends.keys.flatMap { vertex ->
        edgesEnding(vertex).flatMap(::facesOn).distinct().filter { it !in supports && it.surface is BSplineSurface }.map { it to vertex }
    }
    val changed = adjoining.groupBy({ it.first }, { it.second }).mapNotNull { (face, vertices) ->
        val surface = face.surface as BSplineSurface
        val corners = vertices.map { surface.parameters(it.position) }
        val grown = surface.continued(corners.map { it.x }, corners.map { it.y }, radius) ?: return@mapNotNull null
        face to listOf(Face(grown, face.forward, face.loops, face.name, face.origins))
    }.toMap()
    return changed.takeIf { it.isNotEmpty() }?.let { carriedBody(this, it, emptyList()) }
}

internal fun BSplineSurface.continued(us: List<Double>, vs: List<Double>, radius: Double): BSplineSurface? {
    if (weights != null || periodU != null || periodV != null) return null
    val columns = net.first().indices.map { j -> BSplineCurve(degreeU, knotsU, net.map { it[j] }) }
    val along = columns.past(us, radius)
    val rows = along.first().points.indices.map { i -> BSplineCurve(degreeV, knotsV, along.map { it.points[i] }) }
    val across = rows.past(vs, radius)
    if (along === columns && across === rows) return null
    return copy(knotsU = along.first().knots, knotsV = across.first().knots, net = across.map { it.points })
}

private fun List<BSplineCurve>.past(parameters: List<Double>, radius: Double): List<BSplineCurve> {
    val first = first()
    val ends = parameters.map { it - first.from > first.to - it }.distinct().sorted()
    return ends.fold(this) { curves, high ->
        val end = if (high) first.to else first.from
        val speed = curves.minOf { it.derivative(end).length }
        if (speed == 0.0) return@fold curves
        val target = end + (if (high) radius else -radius) / speed
        if (target.isFinite()) curves.map { it.extendedTo(target) } else curves
    }
}
