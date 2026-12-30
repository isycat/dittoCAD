package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.PLACE_ROUNDING
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor

internal class SeamBoundary(private val tool: Body, private val fit: Tolerance) {
    var edgesRead = 0L
        private set

    // A transverse edge through the interior leaves part of the box side on the cut unless the sweep removes it.
    fun remains(side: Face, sweep: Body): Boolean {
        val plane = side.surface as? Plane ?: return false
        return tool.edgesMeeting(side.bounds, fit.linear).any { edge ->
            edgesRead++
            outcomeOf {
                when (val curve = edge.curve) {
                    is Circle -> curveSurfaceContact(curve, edge.start, edge.end, plane, fit).parameters.any { t ->
                        crosses(curve, edge, plane, t) && uncovered(curve.point(t), side, sweep)
                    }
                    else -> crossing(edge, plane)?.let { uncovered(it, side, sweep) } == true
                }
            }.orNull() == true
        }
    }

    private fun uncovered(point: Vec3, side: Face, sweep: Body): Boolean =
        side.locate(point, fit) == Containment.INSIDE && sweep.locate(point, fit) == Containment.OUTSIDE

    // Between successive height extrema the circle must pass from one side to the other within the trim.
    private fun crosses(circle: Circle, edge: Edge, plane: Plane, t: Double): Boolean {
        val normal = plane.frame.z
        val peak = atan2(circle.frame.y dot normal, circle.frame.x dot normal)
        val start = peak + floor((t - peak) / PI) * PI
        val low = maxOf(start, edge.start)
        val high = minOf(start + PI, edge.end)
        if (t <= low || t >= high || !opposite(circle, plane, low, high, fit.linear)) return false
        // The crossing lies within the clearance required by both location tests.
        val round = PLACE_ROUNDING * (circle.frame.origin.length + plane.frame.origin.length + circle.radius)
        val step = (fit.linear - round) / circle.radius
        return step > 0.0 && opposite(circle, plane, maxOf(low, t - step), minOf(high, t + step), round)
    }

    private fun opposite(circle: Circle, plane: Plane, low: Double, high: Double, margin: Double): Boolean {
        val a = plane.signedDistance(circle.point(low))
        val b = plane.signedDistance(circle.point(high))
        if (!a.isFinite() || !b.isFinite()) return false
        return a * b < 0.0 && minOf(abs(a), abs(b)) > margin
    }

    private fun crossing(edge: Edge, plane: Plane): Vec3? {
        val line = edge.curve as? Line ?: return null
        val a = plane.signedDistance(line.point(edge.start))
        val b = plane.signedDistance(line.point(edge.end))
        if (a * b >= 0.0 || minOf(abs(a), abs(b)) <= fit.linear) return null
        return line.point(edge.start + a / (a - b) * (edge.end - edge.start))
    }
}
