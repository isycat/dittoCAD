package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import kotlin.math.abs

internal class DraftPivot(private val was: Face, private val now: Face, private val result: Body, private val fit: Tolerance) {
    fun misses(face: Face, edge: Edge): Boolean {
        val after = result.facesCalled(face.name).singleOrNull() ?: return false
        val line = edge.curve as? Line ?: return false
        return after.following(face, edge, line)?.let { next ->
            when {
                next.startVertex === edge.startVertex -> held(line, edge.endVertex, next.endVertex)
                next.endVertex === edge.endVertex -> held(line, edge.startVertex, next.startVertex)
                else -> false
            }
        } == true
    }

    private fun Face.following(old: Face, edge: Edge, line: Line): Edge? {
        if (surface != old.surface || forward != old.forward) return null
        val near = edgeTree.overlapping(edge.box, fit.linear)
        return near.singleOrNull { edges[it].curve == line }?.let { edges[it] }
    }

    private fun held(line: Line, first: Vertex, last: Vertex): Boolean {
        val before = was.surface as? Plane ?: return false
        val after = now.surface as? Plane ?: return false
        val shared = was.touches(first) && now.touches(last) && first.position.distanceTo(last.position) <= fit.linear
        val fixed = before.frame.origin == after.frame.origin && was.forward == now.forward
        return shared && fixed && crossesAtCorner(before, after, line, first, last)
    }

    private fun Face.touches(vertex: Vertex) = edges.any { it.startVertex === vertex || it.endVertex === vertex }

    // With equal slope signs a positive combination of the normals meets the line between the two crossings.
    private fun crossesAtCorner(before: Plane, after: Plane, line: Line, first: Vertex, last: Vertex): Boolean {
        val a = before.frame.z dot line.direction
        val b = after.frame.z dot line.direction
        if (a * b <= 0.0 || minOf(abs(a), abs(b)) <= fit.angular) return false
        val pivot = line.point(line.parameter(first.position))
        val start = pivot - line.direction * (before.signedDistance(pivot) / a)
        val end = pivot - line.direction * (after.signedDistance(pivot) / b)
        return start.distanceTo(first.position) <= fit.linear && end.distanceTo(last.position) <= fit.linear &&
            start.distanceTo(end) <= fit.linear
    }
}
