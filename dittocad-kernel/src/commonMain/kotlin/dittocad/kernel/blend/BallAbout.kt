package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import kotlin.math.PI

/**
 * The ball of a fillet round an arc [edge] of its own radius, centred at [centre]. Read about an axis square to the
 * middle of its face, which leaves its poles and its seam off the face; round an arc of half a turn or more every such
 * axis has a pole on the face, and it is read about the arc's own axis instead, its pole the apex where the face closes
 * on the arc's axis and its seam in the arc's gap.
 */
internal fun ballAbout(centre: Vec3, edge: Edge, size: Double): Sphere {
    val circle = edge.curve as Circle
    val up = (circle.frame.origin - centre).normalized()
    val ends = listOf(edge.start, edge.end).map { (circle.point(it) - circle.frame.origin).normalized() }
    if (edge.end - edge.start >= PI - HALF_TURN) {
        val gap = (circle.point(edge.start - (2 * PI - (edge.end - edge.start)) / 2) - circle.frame.origin).normalized()
        return Sphere(Frame(centre, gap, up cross gap), size)
    }
    val middle = (up + ends[0] + ends[1]).normalized()
    val pole = (middle cross up).normalized()
    return Sphere(Frame(centre, middle, pole cross middle), size)
}

/** How near half a turn, in radians, an arc turns for its two ends to point apart along a line. */
private const val HALF_TURN = 1e-6
