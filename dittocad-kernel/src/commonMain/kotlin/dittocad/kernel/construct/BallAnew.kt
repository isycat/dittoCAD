package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.abs

/**
 * The ball where three rounds of its radius meet at a corner, made anew where the move leaves them: its centre where
 * their middle lines then meet, each round made anew or left as it was, and it touches each along the circle round its
 * centre square to that round's middle line there. A corner rounded three ways, pulled with a wall beside it that the
 * move parts from one of its rounds, keeps its ball. Where its rounds are resized it is made at their new [radius].
 */
internal class BallAnew(
    private val ball: Face,
    val sphere: Sphere,
    private val sides: List<List<Face>>,
    private val tolerance: Tolerance,
    private val radius: Double = sphere.radius,
) : RoundAnew {
    override val face: FaceName get() = ball.name

    private val between: Set<FaceName> = sides.flatten().mapTo(LinkedHashSet()) { it.name }

    private val middle: Vec3 = ball.edges.first().midpoint

    /** Whether the ball holds the body on the side of its centre: a patch a file wrote for it may face the other way. */
    private val outward: Boolean = (ball.normalAt(middle) dot (middle - sphere.frame.origin)) > 0.0

    /** [edge]'s curve as the great circle of the ball it is, running the way it ran: its own, or the one a file wrote a B-spline for. */
    private fun greatOf(edge: Edge): Circle? = edge.curve as? Circle ?: run {
        val (start, mid, end) = listOf(edge.curve.point(edge.start), edge.midpoint, edge.curve.point(edge.end))
            .map { it - sphere.frame.origin }
        val z = (start cross mid).normalized()
        val fit = sphere.radius * FITTED
        Circle(Frame(sphere.frame.origin, start.normalized(), z cross start.normalized()), sphere.radius).takeIf {
            listOf(start, mid, end).all { abs(it.length - sphere.radius) <= fit && abs(it dot z) <= fit }
        }
    }

    private fun notBuilt(what: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(middle), listOf(ball.name) + between)

    override fun touches(face: Face): Boolean = face.name in between

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Ball(placing)

    /** The middle line of [round], one of the ball's, lying on [surface]. */
    private fun spineOf(round: Face, surface: Surface): Curve = when (surface) {
        is Cylinder -> Line(surface.frame.origin, surface.frame.z)
        is Torus -> Circle(surface.frame, surface.major)
        is Pipe -> surface.spine
        // A round of another kind that stays, as a file's B-spline: the ball stays on its middle line, which
        // runs through the ball's centre square to the circle the two touch along.
        else -> stayingSpine(round, surface)
    }

    private fun stayingSpine(round: Face, now: Surface): Curve {
        val circle = ball.edges.firstOrNull { it in round.edges }?.curve as? Circle
        if (now != round.surface || circle == null) {
            notBuilt("the middle line of a round beside the ball could not be found")
        }
        return Line(sphere.frame.origin, circle.frame.z)
    }

    private fun off(spines: List<Curve>, centre: Vec3): Double = spines.maxOf { it.point(it.parameter(centre)).distanceTo(centre) }

    /**
     * How near one point its rounds' middle lines must meet where the move leaves them: as near as they did where the
     * ball lay, which for a file's rounds, a little off touching the faces they run between, is not the resolution.
     */
    private val meeting: Double by lazy {
        maxOf(tolerance.linear, off(sides.map { spineOf(it.first(), it.first().surface) }, sphere.frame.origin) * LOOSER)
    }

    private inner class Ball(placing: RoundAnew.Placing) : RoundAnew.Made {
        private val rolled = sides.map { placing.surfaceOf(it.first()) }
        private val spines = sides.mapIndexed { i, side -> spineOf(side.first(), rolled[i]) }

        private val centre = SpineMeeting(spines, tolerance).near(sphere.frame.origin)
            .takeIf { it.isFinite && off(spines, it) <= meeting }
            ?: notBuilt("the rounds round a ball no longer meet at one point where the move leaves them")

        private val axes = rolled.mapIndexedNotNull { i, surface ->
            (surface as? Pipe)?.let { sides[i].first().name to axis(it) }
        }.toMap()

        private fun axis(pipe: Pipe): Vec3 {
            val t = pipe.spine.parameter(centre)
            val velocity = pipe.spine.derivative(t)
            val rate = pipe.law?.rate(t) ?: pipe.rate
            val radiusFits = abs(pipe.radiusAt(t) - radius) <= tolerance.linear
            val square = abs(rate) <= tolerance.angular * velocity.length && abs(rate) * radius <= tolerance.linear * velocity.length
            val regular = velocity.isFinite && velocity.length > 0.0
            if (!radiusFits || !square || !regular) {
                notBuilt("the swept round has no great circle of the ball at their meeting")
            }
            return velocity.normalized()
        }

        private val by: Vec3 = centre - sphere.frame.origin

        override val surface: Surface = Sphere(sphere.frame.copy(origin = centre), radius)

        override fun gone(p: Vec3): Vec3 = by

        override val turned: Boolean = outward != ball.forward

        override val distance: Double = -surface.signedDistance(middle) * if (outward) 1.0 else -1.0

        override val spine: Curve? get() = null

        // A face its rounds run between it touches at one point, the foot of its centre there: a corner a file wrote
        // a little off that point is not carried on as far off it.
        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 {
            val q = (if (on in rolled) p + by else centre - on.gradient(centre) * on.signedDistance(centre)).let {
                centre + (it - centre).normalized() * radius
            }
            return q - on.gradient(q) * on.signedDistance(q)
        }

        override fun section(edge: Edge, beside: Curve?): Curve = carried(edge)

        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            if (!touches(beside)) notBuilt("a ball made anew beside ${beside.name}, which it ran smoothly into, is not built yet")
            val was = greatOf(edge) ?: return carried(edge)
            val square = when (on) {
                is Cylinder -> on.frame.z
                is Pipe -> axes[beside.name] ?: axis(on)
                is Torus -> (centre - on.frame.origin).let { it - on.frame.z * (it dot on.frame.z) }.normalized() cross on.frame.z
                // A round of another kind that stays: the circle the ball touches it along keeps its way.
                beside.surface -> was.frame.z
                else -> notBuilt("a ball made anew beside a ${on::class.simpleName} is not built yet")
            }
            val z = if ((square dot was.frame.z) < 0.0) square * -1.0 else square
            val across = was.frame.x - z * (was.frame.x dot z)
            val x = if (across.length > tolerance.angular) across.normalized() else z.anyPerpendicular()
            return Circle(Frame(centre, x, z cross x), radius)
        }

        /** [edge]'s curve carried with the ball. */
        private fun carried(edge: Edge): Curve = greatOf(edge)?.let { Circle(it.frame.copy(origin = it.frame.origin + by), radius) }
            ?: notBuilt("a ball made anew ending along a ${edge.curve::class.simpleName} is not built yet")
    }

    companion object {
        /** The rounds a ball made anew lies between. */
        const val SIDES = 3

        /** How many times as far apart as they met its rounds' middle lines may meet where a move leaves them. */
        private const val LOOSER = 4.0

        /** How far off its ball, in radii, a patch a file fitted to it may lie, and an edge of it off its great circle. */
        private const val FITTED = 5e-3

        /** At how many places each way such a patch is looked at. */
        private const val SAMPLES = 8

        private const val HALF = 0.5

        /** The box of its surface's parameters round [face]'s edges' points. */
        private fun spanOf(face: Face): Pair<ClosedFloatingPointRange<Double>, ClosedFloatingPointRange<Double>> {
            val uvs = face.edges.flatMap { edge ->
                (0..SAMPLES).map { k -> face.surface.parameters(edge.curve.point(edge.start + (edge.end - edge.start) * k / SAMPLES)) }
            }
            return (uvs.minOf { it.x }..uvs.maxOf { it.x }) to (uvs.minOf { it.y }..uvs.maxOf { it.y })
        }

        /**
         * How far off its circle a spline [edge] of a file's patch [face] may lie and still be read as its arc: as far as
         * the file laid it off the patch, a few points gauged ([FIT_MARGIN]); no further where it lies off the patch
         * further than a file is held to ([LOOSEST_FIT]), which is not loose but wrong.
         */
        private fun laidWithin(face: Face, edge: Edge): Double =
            (face.strays[edge] ?: 0.0).let { stray -> if (stray <= LOOSEST_FIT) stray * FIT_MARGIN else 0.0 }

        /** The share of a ball's radius below which an arc of its patch is no section of it, but where it runs out to nothing. */
        private const val RUN_OUT = 0.1

        /**
         * The ball [face] is: its own sphere, or the one a file fitted a B-spline patch to where three rounds meet, or
         * set such a patch off from, as the outside of a shell's corner, an
         * edge of it at least a great circle of that ball and all of it lying on the ball as nearly as a file fits
         * such a patch (cut bench cup: 0.005 mm off a ball of 3). Null for any other face.
         */
        fun sphereOf(face: Face): Sphere? = face.surface as? Sphere ?: face.surface.splineBase?.let {
            // Its arcs, a file's splines among them, each read as nearly as the file laid it on the patch; one too short to be
            // any ball's section, where it runs out on a face, is none.
            val circles = face.edges.mapNotNull { Swept.arcOf(it, laidWithin(face, it)) }.sortedByDescending { it.radius }
            val (centre, radius) = circles.firstOrNull()?.let { it.frame.origin to it.radius } ?: return null
            val great = circles.filter { it.radius >= radius * RUN_OUT }
                .all { it.frame.origin.distanceTo(centre) <= radius * FITTED && abs(it.radius - radius) <= radius * FITTED }
            // Looked at within its borders: where it closes to a point, a patch set off from another has no one normal.
            // Those are its edges', not its surface's, which may run on past where the file ended it, as for a face beside it moved.
            val (u, v) = spanOf(face)
            val at = { x: Double, y: Double ->
                face.surface.point(Vec2(u.start + (u.endInclusive - u.start) * x, v.start + (v.endInclusive - v.start) * y))
            }
            val places = (0 until SAMPLES).flatMap { i -> (0 until SAMPLES).map { j -> at((i + HALF) / SAMPLES, (j + HALF) / SAMPLES) } }
            // Its poles stand off the patch: its middle lies on the equator.
            val out = (at(HALF, HALF) - centre).normalized()
            val z = (out cross circles.first().frame.z).takeIf { it.length > FITTED }?.normalized() ?: circles.first().frame.x
            Sphere(Frame(centre, out, z cross out), radius).takeIf {
                great && places.all { abs(it.distanceTo(centre) - radius) <= radius * FITTED }
            }
        }
    }
}
