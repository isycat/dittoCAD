package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.SPACE_DIMENSIONS
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class RimMiter(
    private val body: Body,
    private val open: Set<FaceName>,
    private val thickness: Double,
    private val fit: Tolerance,
) {
    fun join(edge: Edge, sides: Pair<Face, Face>): Body? {
        if (open.isEmpty()) return null
        val first = opening(edge.startVertex)
        val last = opening(edge.endVertex)
        if (first == null && last == null) return null
        val span = edge.endVertex.position - edge.startVertex.position
        val axis = span.normalized()
        val (a, b) = sides.toList().map { it.normalAt(edge.midpoint) }
        val section = Section(a, b)
        val low = section.end(edge.startVertex.position, -axis, first)
        val high = section.end(edge.endVertex.position, axis, last)
        if (low.depth + high.depth >= span.length - fit.linear || maxOf(low.depth, high.depth) <= fit.linear) return null
        val panels = section.sides(axis, low, high) + low.faces + high.faces
        return buildPolyhedronBody(panels, fit)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun opening(vertex: Vertex): Vec3? {
        val edges = body.edgesEnding(vertex)
        if (edges.size != SPACE_DIMENSIONS.toInt() || edges.any { it.curve !is Line }) return null
        val face = edges.flatMap(body::facesOn).distinct().singleOrNull { it.name in open && it.surface is Plane }
        return face?.normalAt(vertex.position)
    }

    private class End(val rim: List<List<Vec3>>, val faces: List<Pair<List<Vec3>, Vec3>>, val depth: Double)

    private inner class Section(val a: Vec3, val b: Vec3) {
        private val left = a * -thickness
        private val right = b * -thickness
        private val corner = (left + right) / (1.0 + (a dot b))
        private val offsets = listOf(Vec3.ZERO, left, corner, right)

        fun sides(axis: Vec3, low: End, high: End) = offsets.indices.map { i ->
            val start = offsets[i]
            val finish = offsets[(i + 1) % offsets.size]
            val normal = ((finish - start) cross axis).normalized()
            val out = if ((normal dot (start + finish - corner)) > 0) normal else -normal
            (low.rim[i] + high.rim[i].asReversed()) to out
        }

        fun end(at: Vec3, axis: Vec3, opening: Vec3?): End {
            val end = opening?.takeIf { (it dot axis) < -fit.angular }?.let { direction ->
                // The end plane of each wall contains its inward normal and the edge along the opening.
                fun plane(n: Vec3) = (direction - n * (n dot direction)) / (direction dot axis)
                folded(at, axis, plane(a), plane(b))
            }
            if (end != null) return end
            val loop = offsets.map { at + it }
            return End((loop + at).zipWithNext { x, y -> listOf(x, y) }, listOf(loop to axis), 0.0)
        }

        private fun folded(at: Vec3, axis: Vec3, u: Vec3, v: Vec3): End? {
            val x = u dot corner
            val y = v dot corner
            val d = v dot left
            val e = u dot right
            if (minOf(x, y, d, e) <= fit.linear) return null
            val first = at + left
            val last = at + right
            val meet = at + corner - axis * minOf(x, y)
            // The difference between the two end heights is affine along each side of the section.
            val start = if (x > y) left else right
            val gap = if (x > y) d else e
            val point = start + (corner - start) * (gap / (gap + abs(x - y)))
            val depth = u dot point
            val split = at + point - axis * depth
            val ridge = listOfNotNull(split.takeIf { it.distanceTo(meet) > fit.linear })
            val before = ridge.takeIf { x > y }.orEmpty()
            val after = ridge.takeIf { x < y }.orEmpty()
            val rim = listOf(listOf(at, first), listOf(first) + before + meet, listOf(meet) + after + last, listOf(last, at))
            val one = listOf(at, first) + if (before.isEmpty()) listOf(meet) + after else before
            val two = listOf(at, last) + if (after.isEmpty()) listOf(meet) + before else after
            return End(rim, listOf(one to u.normalized(), two to v.normalized()), maxOf(depth, minOf(x, y)))
        }
    }
}
