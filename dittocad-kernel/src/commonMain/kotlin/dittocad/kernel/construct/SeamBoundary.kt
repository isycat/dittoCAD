package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.abs

internal class SeamBoundary(private val tool: Body, private val fit: Tolerance) {
    var edgesRead = 0L
        private set

    // A transverse edge through the interior leaves part of the box side on the cut unless the sweep removes it.
    fun remains(side: Face, sweep: Body): Boolean {
        val plane = side.surface as? Plane ?: return false
        return tool.edgesMeeting(side.bounds, fit.linear).any { edge ->
            edgesRead++
            val point = crossing(edge, plane) ?: return@any false
            outcomeOf {
                side.locate(point, fit) == Containment.INSIDE && sweep.locate(point, fit) == Containment.OUTSIDE
            }.orNull() == true
        }
    }

    private fun crossing(edge: Edge, plane: Plane): Vec3? {
        val line = edge.curve as? Line ?: return null
        val a = plane.signedDistance(line.point(edge.start))
        val b = plane.signedDistance(line.point(edge.end))
        if (a * b >= 0.0 || minOf(abs(a), abs(b)) <= fit.linear) return null
        return line.point(edge.start + a / (a - b) * (edge.end - edge.start))
    }
}
