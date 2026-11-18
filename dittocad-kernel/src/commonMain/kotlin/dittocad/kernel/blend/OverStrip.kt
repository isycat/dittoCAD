package dittocad.kernel.blend

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * A fillet along a closed edge whose face on one side, [strip], is a ring narrower than the fillet: its other rim, [past],
 * is a valley where the ring meets the face beyond it, [beyond]. The ball that touches the edge's other face and
 * [beyond] passes over the whole ring without touching it, so that is the ball that rolls: the fillet lies between the
 * edge's other face and [beyond], two faces that share no edge, and the ring lies under it, gone with [past]. [uses] are
 * the edge's uses with the ring's given to [beyond], whose side of the edge it takes.
 */
internal class OverStrip private constructor(val strip: Face, val past: Edge, val beyond: Face, val uses: List<Pair<Face, Coedge>>) {
    /**
     * Whether [ball], rolled along [edge] between [other] and [beyond], passes over the ring all round: its centre stays
     * at least its radius from the ring's surface, it touches each of its faces within them, and both of the ring's rims
     * lie under it, between its two contacts and outside it, so the ring's whole face does.
     */
    private fun buried(edge: Edge, ball: RollingBall, other: Face, tolerance: Tolerance): Boolean =
        (0 until STATIONS).all { station -> holds(edge, ball, other, station, tolerance) }

    /** Whether [buried] holds at the [station]th place round [edge]. */
    private fun holds(edge: Edge, ball: RollingBall, other: Face, station: Int, tolerance: Tolerance): Boolean {
        val onEdge = edge.curve.point(edge.start + (edge.end - edge.start) * station / STATIONS)
        val centre = ball.path.point(ball.path.parameter(onEdge))
        val (onOther, onBeyond) = listOf(other, beyond).map { face -> ball.contactOn(face).let { it.point(it.parameter(centre)) } }
        val clear = abs(strip.surface.signedDistance(centre)) >= ball.size - tolerance.linear
        val touching = other.locate(onOther, tolerance) != Containment.OUTSIDE && beyond.locate(onBeyond, tolerance) != Containment.OUTSIDE
        val corner = Corner(centre, onOther, onBeyond, ball.size + tolerance.linear)
        return clear && touching && listOf(onEdge, past.curve.point(past.curve.parameter(onEdge))).all(corner::fills)
    }

    /** The corner a ball at [centre] of radius up to [size], touching at [one] and [other], fills. */
    private class Corner(val centre: Vec3, val one: Vec3, val other: Vec3, val size: Double) {
        /** Whether [p] lies in it: outside the ball, between the two contacts. */
        fun fills(p: Vec3): Boolean =
            p.distanceTo(centre) > size && ((p - one) dot (other - one)) > 0.0 && ((p - other) dot (one - other)) > 0.0
    }

    companion object {
        /** How many places round the edge the ball is checked to pass over the ring. */
        private const val STATIONS = 8

        /**
         * The fillet along [edge], whose uses are [users], over a ring beside it, where one of its two faces is such a
         * ring and the ball [rolled] between the other face and the face past the ring passes over the ring all round;
         * null otherwise. [uses] gives each edge's uses; [rolled] is null where no ball rolls between those faces.
         */
        fun of(
            edge: Edge,
            users: List<Pair<Face, Coedge>>,
            uses: Map<Edge, List<Pair<Face, Coedge>>>,
            tolerance: Tolerance,
            rolled: (List<Pair<Face, Coedge>>) -> RollingBall?,
        ): OverStrip? = if (!edge.isClosed) {
            null
        } else {
            users.firstNotNullOfOrNull { (strip, use) ->
                val other = users.single { it.first !== strip }.first
                val past = farRim(strip, edge)
                val beyond = past?.let { uses[it] }?.takeIf { it.size == 2 }?.map { it.first }?.singleOrNull { it !== strip }
                val over = past?.takeIf { valley(it, uses.getValue(it), tolerance) }?.let { rim ->
                    beyond?.takeIf { it !== other }?.let { face ->
                        OverStrip(strip, rim, face, users.map { if (it.first === strip) face to use else it })
                    }
                }
                over?.let { rolled(it.uses) }?.takeIf { ball -> over.buried(edge, ball, other, tolerance) }?.let { over }
            }
        }

        /** The other rim of [strip] where it is a ring between [edge] and one closed edge, each a loop of its own; null otherwise. */
        private fun farRim(strip: Face, edge: Edge): Edge? = strip.loops
            .takeIf { loops -> loops.size == 2 && loops.all { it.coedges.size == 1 } }
            ?.map { it.coedges.single().edge }
            ?.singleOrNull { it !== edge }
            ?.takeIf { it.isClosed }

        /** Whether the faces either side of [edge] meet in a valley: the second turns up towards the first's side of it. */
        private fun valley(edge: Edge, uses: List<Pair<Face, Coedge>>, tolerance: Tolerance): Boolean {
            val first = uses.singleOrNull { it.second.forward }?.first ?: return false
            val second = uses.singleOrNull { !it.second.forward }?.first ?: return false
            val t = (edge.start + edge.end) / 2
            val at = edge.curve.point(t)
            return ((first.normalAt(at) cross edge.curve.derivative(t).normalized()) dot second.normalAt(at)) > tolerance.angular
        }
    }
}
