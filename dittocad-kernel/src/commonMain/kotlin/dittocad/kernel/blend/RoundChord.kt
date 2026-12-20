package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

internal class RoundChord(val edge: Edge, val ends: Pair<Vec2, Vec2>, private val steps: Int) {
    // Every point of this arc is within its sagitta of the corresponding chord.
    fun away(centre: Vec2, reach: Double): Boolean {
        val circle = edge.curve as Circle
        val (a, b) = ends
        val delta = b - a
        val along = (((centre - a) dot delta) / (delta dot delta)).coerceIn(0.0, 1.0)
        val sine = sin((edge.end - edge.start) / (4 * steps))
        val sagitta = 2 * circle.radius * sine * sine
        return centre.distanceTo(a + delta * along) > reach + sagitta
    }
}

// Internally tangent arcs have crossing chords. Any actual crossing lies where their two spheres meet.
internal fun arcsApart(a: RoundChord, b: RoundChord, plane: Plane, tolerance: Tolerance): Boolean {
    val first = a.edge.curve as? Circle ?: return false
    val second = b.edge.curve as? Circle ?: return false
    val vertex = listOf(a.edge.startVertex, a.edge.endVertex).singleOrNull {
        it === b.edge.startVertex || it === b.edge.endVertex
    } ?: return false
    val between = second.frame.origin - first.frame.origin
    val d = between.length
    val diff = first.radius - second.radius
    val within = tolerance.linear
    val tangent = d > within && abs(abs(diff) - d) <= within
    return tangent && run {
        val axis = between / d
        val height = (d + (diff / d) * (first.radius + second.radius)) / 2
        val centre = first.frame.origin + axis * height
        val radius = sqrt(maxOf(0.0, (first.radius - height) * (first.radius + height)))
        val point = plane.parameters(centre)
        centre.distanceTo(vertex.position) <= within &&
            (a.away(point, radius + within) || b.away(point, radius + within))
    }
}
