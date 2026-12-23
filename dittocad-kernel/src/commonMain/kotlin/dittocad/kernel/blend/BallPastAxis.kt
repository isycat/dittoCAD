package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * A ball rolled round a circular edge between two faces turned about the edge's axis, each a straight line in section,
 * whose centre lies on the axis or past it: a ball larger than the cylinder it rolls inside. The faces' offsets by the
 * radius have nothing left on the edge's side of the axis, yet the ball touches both faces all the same, each centre
 * across the axis from where it touches. The ball's surface is then the inner lobe of a torus whose tube reaches past
 * its axis: the stretch between the two contacts is as smooth as any torus's, and lies clear of the axis as the contacts
 * do. It is a [Torus] whose [Torus.major] is negative, the centre of the tube at each turn lying across the axis.
 */
internal class BallPastAxis private constructor(
    /** The ball's centre where it touches the faces beside the edge's middle. */
    val centre: Vec3,
    /** The circle the ball's centre runs round, a point where the centre stays on the axis. */
    val path: Circle,
    val surface: Torus,
    val firstContact: Circle,
    val secondContact: Circle,
) {
    companion object {
        /**
         * The ball between the two [faces] along [edge], its centre [side] off each along its normal, where that centre
         * lies on or past the axis; null where the edge is no such circle, or the centre stays on the edge's side of the axis.
         */
        fun of(edge: Edge, faces: Pair<Face, Face>, side: Double, tolerance: Tolerance): BallPastAxis? {
            val circle = edge.curve as? Circle ?: return null
            val (origin, axis) = circle.frame.origin to circle.frame.z
            val turned = faces.toList().all { turnedAbout(it.surface, origin, axis, tolerance) }
            if (!turned) return null
            val middle = circle.point((edge.start + edge.end) / 2)
            val outward = (middle - origin).normalized()
            val (a, b) = faces.first.normalAt(middle) to faces.second.normalAt(middle)
            // In the section through the middle both faces are lines: the centre is the radius off each, on the ball's side.
            val centre = middle + (a + b) * (side / (1.0 + (a dot b)))
            val across = (centre - origin) dot outward
            if (across > tolerance.linear) return null
            val height = (centre - origin) dot axis
            val frame = Frame(origin + axis * height, circle.frame.x, circle.frame.y)
            val contact = { normal: Vec3 ->
                val foot = centre - normal * side
                Circle(Frame(origin + axis * ((foot - origin) dot axis), circle.frame.x, circle.frame.y), (foot - origin) dot outward)
            }
            // Across the axis from the edge: along an arc the centres run as the edge does, each across from its point of it.
            val path = if (edge.isClosed) Circle(frame, -across) else Circle(Frame(frame.origin, -frame.x, -frame.y), -across)
            // Only the stretch of the ball between its two contacts is the round: it is one where both lie on the edge's
            // side of the axis. A ball too large for an inside corner touches the floor across the axis, and is none.
            val contacts = listOf(contact(a), contact(b)).takeIf { made -> made.all { it.radius > tolerance.linear } }
            return contacts?.let { (first, second) -> BallPastAxis(centre, path, Torus(frame, across, abs(side)), first, second) }
        }

        /** Whether [surface] is turned about the axis through [origin] along [axis] with a straight line for its section. */
        fun turnedAbout(surface: Surface, origin: Vec3, axis: Vec3, tolerance: Tolerance): Boolean {
            val onAxis = { p: Vec3 -> ((p - origin) cross axis).length <= tolerance.linear }
            return when (surface) {
                is Plane -> (surface.frame.z cross axis).length <= tolerance.angular
                is Cylinder -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin)
                is Cone -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin)
                else -> false
            }
        }
    }
}
