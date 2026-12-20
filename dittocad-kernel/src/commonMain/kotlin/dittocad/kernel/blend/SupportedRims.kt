package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

internal class SupportedRims(
    private val body: Body,
    private val base: Face,
    private val origin: Vec3,
    private val up: Vec3,
    tolerance: Tolerance,
) {
    private val epsilon = tolerance.linear

    private class Trim(val wall: Face, val old: Edge, val exact: Edge)

    private fun included(rows: List<List<Vec3>>, profile: List<Vec3>) = rows.zip(profile).all { (row, point) ->
        val first = (row.first() - point) dot up
        val last = (row.last() - point) dot up
        minOf(first, last) <= epsilon && maxOf(first, last) >= -epsilon
    }

    // Only the two monotone curves between the same end posts can represent this section.
    private fun projected(shape: BSplineSurface, rim: Edge): Edge? {
        val alongU = shape.degreeV == 1
        val rows = if (alongU) shape.net else shape.net.first().indices.map { j -> shape.net.map { it[j] } }
        val knots = if (alongU) shape.knotsU else shape.knotsV
        val degree = if (alongU) shape.degreeU else shape.degreeV
        if (shape.weights != null || degree != 2) return null
        val chord = (rim.endVertex.position - rim.startVertex.position).normalized()
        val profile = rows.map { row -> row.first() + up * ((origin - row.first()) dot up) }
        val same = ((profile.last() - profile.first()) dot chord) > 0.0
        val points = if (same) profile else profile.asReversed()
        val active = if (same) knots else knots.asReversed().map { knots.first() + knots.last() - it }
        val curve = BSplineCurve(degree, active, points)
        val monotone = points.zipWithNext().all { (x, y) -> ((y - x) dot chord) > epsilon }
        val reaches = curve.point(curve.from).distanceTo(rim.startVertex.position) <= epsilon &&
            curve.point(curve.to).distanceTo(rim.endVertex.position) <= epsilon
        val valid = monotone && reaches && included(rows, profile)
        return if (valid) Edge(curve, curve.from, curve.to, rim.startVertex, rim.endVertex) else null
    }

    // Splitting the fitted edge leaves its point off the wall. The wall's exact plane section lies on both supports.
    private fun trim(face: Face): Trim? {
        val shape = face.surface as? BSplineSurface ?: return null
        val rim = face.edges.singleOrNull { base in body.facesOn(it) } ?: return null
        val curve = rim.curve as? BSplineCurve ?: return null
        val gap = face.strays[rim] ?: 0.0
        if (curve.degree == 2 || gap <= epsilon || gap > LOOSEST_FIT) return null
        val chord = (rim.endVertex.position - rim.startVertex.position).normalized()
        if (curve.points.zipWithNext().any { (x, y) -> ((y - x) dot chord) <= epsilon }) return null
        return projected(shape, rim)?.let { Trim(face, rim, it) }
    }

    private fun replaced(face: Face, edges: Map<Edge, Edge>): Face = face.withLoops(
        face.loops.map { loop ->
            if (loop.coedges.none { it.edge in edges }) {
                loop
            } else {
                Loop(loop.coedges.map { use -> edges[use.edge]?.let { use.copy(edge = it) } ?: use })
            }
        },
    )

    fun on(walls: List<Face>): Body? {
        val trims = walls.mapNotNull(::trim)
        if (trims.isEmpty()) return null
        val edges = trims.associate { it.old to it.exact }
        val changes = (trims.map(Trim::wall) + base).associateWith { listOf(replaced(it, edges)) }
        return carriedBody(body, changes, emptyList())
    }
}
