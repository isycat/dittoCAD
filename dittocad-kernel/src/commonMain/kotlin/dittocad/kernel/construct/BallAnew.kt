package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * The ball where three rounds of its radius meet at a corner, made anew where the move leaves them: its centre where
 * their middle lines then meet, each round made anew or left as it was, and it touches each along the circle round its
 * centre square to that round's middle line there. A corner rounded three ways, pulled with a wall beside it that the
 * move parts from one of its rounds, keeps its ball.
 */
internal class BallAnew(private val ball: Face, private val sides: List<List<Face>>, private val tolerance: Tolerance) : RoundAnew {
    override val face: FaceName get() = ball.name

    private val sphere = ball.surface as Sphere

    private val between: Set<FaceName> = sides.flatten().mapTo(HashSet()) { it.name }

    private val middle: Vec3 = ball.edges.first().midpoint

    private fun notBuilt(what: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(middle), listOf(ball.name) + between)

    override fun touches(face: Face): Boolean = face.name in between

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Ball(placing)

    private inner class Ball(placing: RoundAnew.Placing) : RoundAnew.Made {
        private val spines: List<Curve> = sides.map { side ->
            val round = side.first()
            when (val surface = placing.surfaceOf(round)) {
                is Cylinder -> Line(surface.frame.origin, surface.frame.z)
                is Torus -> Circle(surface.frame, surface.major)
                // A round of another kind that stays, as a file's B-spline: the ball stays on its middle line, which
                // runs through the ball's centre square to the circle the two touch along.
                else -> stayingSpine(round, surface)
            }
        }

        private fun stayingSpine(round: Face, now: Surface): Curve {
            val circle = ball.edges.firstOrNull { it in round.edges }?.curve as? Circle
            if (now != round.surface || circle == null) {
                notBuilt("a ball between rounds other than cylinders and tori is not made anew yet")
            }
            return Line(sphere.frame.origin, circle.frame.z)
        }

        /** Where the middle lines meet: each step takes the middle of the feet on them, from where the ball was. */
        private val centre: Vec3 = generateSequence(sphere.frame.origin) { c ->
            spines.map { it.point(it.parameter(c)) }.reduce(Vec3::plus) / spines.size.toDouble()
        }.take(MEETING_STEPS).last().also { c ->
            if (spines.any { it.point(it.parameter(c)).distanceTo(c) > tolerance.linear }) {
                notBuilt("the rounds round a ball no longer meet at one point where the move leaves them")
            }
        }

        private val by: Vec3 = centre - sphere.frame.origin

        override val surface: Surface = Sphere(sphere.frame.copy(origin = centre), sphere.radius)

        override fun gone(p: Vec3): Vec3 = by

        override val distance: Double = -surface.signedDistance(middle) * if (ball.forward) 1.0 else -1.0

        override val spine: Curve? get() = null

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 {
            val q = centre + (p + by - centre).normalized() * sphere.radius
            return q - on.gradient(q) * on.signedDistance(q)
        }

        override fun section(edge: Edge, beside: Curve?): Curve = carried(edge)

        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            if (!touches(beside)) notBuilt("a ball made anew beside ${beside.name}, which it ran smoothly into, is not built yet")
            val was = edge.curve as? Circle ?: return carried(edge)
            val square = when (on) {
                is Cylinder -> on.frame.z
                is Torus -> (centre - on.frame.origin).let { it - on.frame.z * (it dot on.frame.z) }.normalized() cross on.frame.z
                // A round of another kind that stays: the circle the ball touches it along keeps its way.
                beside.surface -> was.frame.z
                else -> notBuilt("a ball made anew beside a ${on::class.simpleName} is not built yet")
            }
            val z = if ((square dot was.frame.z) < 0.0) square * -1.0 else square
            val x = (was.frame.x - z * (was.frame.x dot z)).normalized()
            return Circle(Frame(centre, x, z cross x), sphere.radius)
        }

        /** [edge]'s curve carried with the ball. */
        private fun carried(edge: Edge): Curve = when (val curve = edge.curve) {
            is Circle -> Circle(curve.frame.copy(origin = curve.frame.origin + by), curve.radius)
            else -> notBuilt("a ball made anew ending along a ${curve::class.simpleName} is not built yet")
        }
    }

    companion object {
        /** The rounds a ball made anew lies between. */
        const val SIDES = 3

        private const val MEETING_STEPS = 200
    }
}
