package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge

/**
 * The ball of a fillet round an arc [edge] of its own radius, centred at [centre], read about an axis square to the
 * middle of its face, which leaves its poles and its seam off the face.
 */
internal fun ballAbout(centre: Vec3, edge: Edge, size: Double): Sphere {
    val circle = edge.curve as Circle
    val up = (circle.frame.origin - centre).normalized()
    val ends = listOf(edge.start, edge.end).map { (circle.point(it) - circle.frame.origin).normalized() }
    val middle = (up + ends[0] + ends[1]).normalized()
    val pole = (middle cross up).normalized()
    return Sphere(Frame(centre, middle, pole cross middle), size)
}
