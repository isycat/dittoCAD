package dittocad.kernel.blend

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * The ball of a fillet of a cylinder's own [radius] along an edge where a slanted plane or a cone meets the cylinder: a
 * ball touching a cylinder of its own radius from its axis's side has its centre on the axis, and a radius off the other
 * face it is pinned to the one point there. It touches that face at the [apex] alone, as a square top's ball does
 * ([Rim.closesToApex]).
 */
internal class Pinned private constructor(
    /** The cylinder's frame, its z the axis, turned so the edge runs counterclockwise round it. */
    val frame: Frame,
    val radius: Double,
    /** A radius along the axis from the ball's centre, away from the wall. */
    val level: Vec3,
    val apex: Vec3,
) {
    /** The edge between [top] and the cylinder [wall], where they meet at [at]. */
    private class Meeting(val edge: Edge, val top: Pair<Face, Coedge>, val wall: Face, val tolerance: Tolerance) {
        val cylinder = wall.surface as Cylinder
        val axis = cylinder.frame.z
        val at = edge.curve.point((edge.start + edge.end) / 2)
        val normal = top.first.normalAt(at)

        /** How fast the top's distance changes along the axis; none where the top is square to it or runs along it. */
        val slant = (normal dot axis).takeIf { abs(it) > tolerance.angular && (normal cross axis).length > tolerance.angular }

        /** Round a convex wall the ball lies in the solid, a radius inside the top (-1); round a concave one, outside it (1). */
        val side = (at - cylinder.frame.origin).let { it - axis * (it dot axis) }.let {
            if ((wall.normalAt(at) dot it) >
                0.0
            ) {
                -1.0
            } else {
                1.0
            }
        }

        /** Whether the edge turns the way the wall does, as it must for the ball to be pinned: none rounds a post's foot. */
        val turnsWithWall: Boolean get() {
            val travel = edge.curve.derivative((edge.start + edge.end) / 2) * (if (top.second.forward) 1.0 else -1.0)
            return (((normal cross travel) dot wall.normalAt(at)) < 0.0) == (side < 0.0)
        }

        fun pinned(size: Double): Pinned? {
            val rate = slant?.takeIf { turnsWithWall } ?: return null
            val centre = centreAt(axis dot (at - cylinder.frame.origin), side * size, rate) ?: return null
            val apex = top.first.surface.point(top.first.surface.parameters(centre))
            val up = if (((centre - at) dot axis) > 0.0) 1.0 else -1.0
            // The frame the edge runs round counterclockwise, as a circle's own does.
            val start = edge.curve.point(edge.start)
            val counter = ((axis cross (start - cylinder.frame.origin)) dot edge.curve.derivative(edge.start)) > 0.0
            val frame = cylinder.frame.let { if (counter) it else Frame(it.origin, it.x, -it.y) }
            return Pinned(frame, cylinder.radius, centre - axis * (up * size), apex)
        }

        /**
         * The point on the axis that lies [offset] off the top along its outward normal, found from the height [from]
         * along the axis by Newton's steps: the distance runs linearly along the axis for a plane, and nearly so for a
         * cone, at the rate [slant] where the axis meets the top.
         */
        private fun centreAt(from: Double, offset: Double, slant: Double): Vec3? {
            val face = top.first
            val off = { t: Double ->
                face.surface.signedDistance(cylinder.frame.origin + axis * t) * (if (face.forward) 1.0 else -1.0) -
                    offset
            }
            val step = abs(offset) * STEP
            return generateSequence(from - off(from) / slant) { t ->
                val rate = (off(t + step) - off(t - step)) / (2 * step)
                if (abs(rate) <= tolerance.angular) null else t - off(t) / rate
            }.take(STEPS).firstOrNull { abs(off(it)) <= tolerance.linear * CLOSE }?.let { cylinder.frame.origin + axis * it }
        }
    }

    companion object {
        /**
         * The pinned ball of a fillet [section] of [edge] between a cylinder of its radius and a slanted plane or a cone;
         * null for any other edge, or a top square to the axis, which a [Rim] builds round its circle.
         */
        fun of(edge: Edge, uses: List<Pair<Face, Coedge>>, section: Section, tolerance: Tolerance): Pinned? {
            val round = (section as? Section.Round)?.takeUnless { it.varies || edge.isClosed || uses.size != 2 }
            val wall = uses.singleOrNull { it.first.surface is Cylinder }?.first
            val top = uses.firstOrNull { it.first !== wall }?.takeIf { it.first.surface is Plane || it.first.surface is Cone }
            val fits =
                round != null && wall != null && top != null && abs((wall.surface as Cylinder).radius - round.radius) <= tolerance.linear
            return if (fits) Meeting(edge, checkNotNull(top), checkNotNull(wall), tolerance).pinned(checkNotNull(round).radius) else null
        }

        private const val STEPS = 32
        private const val STEP = 1e-3

        /** How far inside the linear tolerance the centre's distance is settled. */
        private const val CLOSE = 1e-3
    }
}
