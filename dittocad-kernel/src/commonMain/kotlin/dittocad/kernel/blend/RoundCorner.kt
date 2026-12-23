package dittocad.kernel.blend

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * The hollow round a pocket's corner is rounded with, between the two walls it joins. It stands in a blend's way only over
 * its own turn, [from] one wall to the other ([to]) as directions out from its axis: past that the walls stand.
 */
internal class RoundCorner private constructor(private val round: Cylinder, private val from: Vec2, private val to: Vec2) {
    /** Whether [p] lies behind the round, past its own turn of the cylinder. */
    fun holdsBack(p: Vec3, tolerance: Tolerance): Boolean {
        val out = flat(round, p)
        return (from cross out) > 0.0 && (out cross to) > 0.0 && out.length > round.radius + tolerance.linear
    }

    /** What lies behind the round within [reach] of its frame's origin. */
    fun behind(reach: Double, name: String, tolerance: Tolerance): Body {
        val far = 2 * reach
        val outline = ProfileLoop.Path(
            from * round.radius,
            listOf(
                Segment.LineTo(from * far),
                Segment.LineTo(unit(from + to) * far),
                Segment.LineTo(to * far),
                Segment.LineTo(to * round.radius),
                Segment.ArcTo(from * round.radius, Vec2(0.0, 0.0), counterclockwise = false),
            ),
        )
        val base = Frame(round.frame.origin - round.frame.z * reach, round.frame.x, round.frame.y)
        return Solids.extrude(Profile(outline), base, far, name, tolerance).orFail()
    }

    companion object {
        /** The corner [wall] rounds where it meets a flat face along [rim]; null where it rounds none, or turns half round or more. */
        fun of(wall: Face, rim: Edge): RoundCorner? {
            val round = wall.surface as? Cylinder ?: return null
            if (wall.forward || rim.isClosed || rim.curve !is Circle) return null
            val (one, other) = listOf(rim.startVertex, rim.endVertex).map { unit(flat(round, it.position)) }
            val within = (one + other) dot flat(round, rim.midpoint) > 0.0
            return when {
                !within -> null
                (one cross other) > 0.0 -> RoundCorner(round, one, other)
                else -> RoundCorner(round, other, one)
            }
        }

        private fun unit(v: Vec2): Vec2 = v * (1 / v.length)

        private fun flat(round: Cylinder, p: Vec3): Vec2 = (p - round.frame.origin).let { Vec2(it dot round.frame.x, it dot round.frame.y) }
    }
}
