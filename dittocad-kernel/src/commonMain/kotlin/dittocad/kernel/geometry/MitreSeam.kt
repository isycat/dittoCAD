package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A ball's centre path in a plane, a line or a circle, with the side of it on which its blend's other face lies: for a
 * line the unit direction across it in the plane, for a circle +1 outwards and -1 inwards.
 */
sealed interface PlanarPath {
    data class Straight(val line: Line, val across: Vec3) : PlanarPath

    data class Round(val circle: Circle, val outward: Double) : PlanarPath
}

/**
 * Where two blends of one [radius] meet whose balls both roll on a planar face: their centres run on [first] and
 * [second], in the plane [frame] (its z towards the face, a radius below it). At height h = r sin φ above that plane each
 * blend's surface lies w = r cos φ beyond its path towards its other face, so the seam is where the two paths moved out by
 * w cross, lifted by h: from the paths' plane at φ = 0 to the face at φ = π/2, where the paths themselves cross. The
 * blends' surfaces touch each other there, but this parameter stays regular. Of two crossings, the one nearer [near].
 */
data class MitreSeam(val first: PlanarPath, val second: PlanarPath, val frame: Frame, val radius: Double, val near: Vec3) : Curve {
    override val period: Double? get() = null

    /** The crossing, in the paths' plane, of the paths moved out by [w], with its rate of change in w. */
    private fun crossing(w: Double): Pair<Vec3, Vec3> {
        val a = moved(first, w)
        val b = moved(second, w)
        return when {
            a is Moved.Line && b is Moved.Line -> lineLine(a, b)
            a is Moved.Line && b is Moved.Ring -> lineRing(a, b)
            a is Moved.Ring && b is Moved.Line -> lineRing(b, a)
            else -> ringRing(a as Moved.Ring, b as Moved.Ring)
        }
    }

    /** A path moved out by w, with how its defining value changes in w. */
    private sealed interface Moved {
        /** The line `n·p = d` in the plane, d growing by [rate] per unit of w. */
        data class Line(val normal: Vec3, val offset: Double, val rate: Double) : Moved

        /** The circle about [centre] of [radius], growing by [rate] per unit of w. */
        data class Ring(val centre: Vec3, val radius: Double, val rate: Double) : Moved
    }

    private fun moved(path: PlanarPath, w: Double): Moved = when (path) {
        is PlanarPath.Straight -> Moved.Line(path.across, (path.line.origin dot path.across) + w, 1.0)
        is PlanarPath.Round -> Moved.Ring(path.circle.frame.origin, path.circle.radius + path.outward * w, path.outward)
    }

    private fun lineLine(a: Moved.Line, b: Moved.Line): Pair<Vec3, Vec3> {
        val up = frame.z
        val origin = frame.origin
        val determinant = (a.normal cross b.normal) dot up
        val solve = { da: Double, db: Double -> ((b.normal cross up) * da - (a.normal cross up) * db) * (1.0 / determinant) }
        return origin + solve(a.offset - (a.normal dot origin), b.offset - (b.normal dot origin)) to solve(a.rate, b.rate)
    }

    private fun lineRing(line: Moved.Line, ring: Moved.Ring): Pair<Vec3, Vec3> {
        val along = frame.z cross line.normal
        val foot = ring.centre + line.normal * (line.offset - (line.normal dot ring.centre))
        val apart = ring.radius * ring.radius - (foot - ring.centre).let { it dot it }
        if (apart <
            0.0
        ) {
            fail(FailureKind.INVALID_INPUT, "two blends' seam leaves their corner", listOf(near), remedy = "use a smaller radius")
        }
        val reach = sqrt(apart)
        val sign = if ((foot + along * reach).distanceTo(near) <= (foot - along * reach).distanceTo(near)) 1.0 else -1.0
        val point = foot + along * (sign * reach)
        val dFoot = line.normal * line.rate
        val dReach = (ring.radius * ring.rate - ((foot - ring.centre) dot dFoot)) / reach
        return point to dFoot + along * (sign * dReach)
    }

    private fun ringRing(a: Moved.Ring, b: Moved.Ring): Pair<Vec3, Vec3> {
        val between = b.centre - a.centre
        val apart = between.length
        val unit = between / apart
        val along = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2 * apart)
        val squared = a.radius * a.radius - along * along
        if (squared <
            0.0
        ) {
            fail(FailureKind.INVALID_INPUT, "two blends' seam leaves their corner", listOf(near), remedy = "use a smaller radius")
        }
        val height = sqrt(squared)
        val across = frame.z cross unit
        val middle = a.centre + unit * along
        val sign = if ((middle + across * height).distanceTo(near) <= (middle - across * height).distanceTo(near)) 1.0 else -1.0
        val dAlong = (a.radius * a.rate - b.radius * b.rate) / apart
        val dHeight = (a.radius * a.rate - along * dAlong) / height
        return a.centre + unit * along + across * (sign * height) to unit * dAlong + across * (sign * dHeight)
    }

    override fun point(t: Double): Vec3 {
        val h = radius * sin(t)
        val w = radius * cos(t)
        return crossing(w).first + frame.z * h
    }

    override fun derivative(t: Double): Vec3 {
        val w = radius * cos(t)
        return crossing(w).second * (-radius * sin(t)) + frame.z * w
    }

    /** The height above the paths' plane gives the parameter at once; a few Newton steps settle it. */
    override fun parameter(p: Vec3): Double {
        var t = asin((((p - frame.origin) dot frame.z) / radius).coerceIn(-1.0, 1.0))
        repeat(NEAREST_STEPS) {
            val h = radius * sin(t)
            val w = radius * cos(t)
            val (at, dAt) = crossing(w)
            val pt = at + frame.z * h
            val velocity = dAt * (-h) + frame.z * w
            t = (t - ((pt - p) dot velocity) / (velocity dot velocity)).coerceIn(0.0, PI / 2)
        }
        return t
    }

    override fun transformed(transform: Transform) = MitreSeam(
        moved(first, transform),
        moved(second, transform),
        frame.transformedKeepingZ(transform),
        radius,
        transform.point(near),
    )

    private fun moved(path: PlanarPath, transform: Transform): PlanarPath = when (path) {
        is PlanarPath.Straight -> PlanarPath.Straight(path.line.transformed(transform), transform.direction(path.across))
        is PlanarPath.Round -> PlanarPath.Round(path.circle.transformed(transform), path.outward)
    }

    /** Where the tangent's share along [axis] changes sign over the quarter turn, bracketed between evenly spread parameters. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = OfNumber { t -> derivative(t) dot axis }
        val found = mutableListOf<Double>()
        var prevT = 0.0
        var prevR = rate(prevT)
        for (i in 1..EXTREME_SAMPLES) {
            val t = PI / 2 * i / EXTREME_SAMPLES
            val r = rate(t)
            if ((prevR <= 0.0) != (r <= 0.0)) found.add(monotoneRoot(rate, prevT, t, prevR, r))
            prevT = t
            prevR = r
        }
        return found
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is MitreSeam &&
                List(PROBES + 1) { PI / 2 * it / PROBES }.all {
                    other.point(other.parameter(point(it))).distanceTo(point(it)) <=
                        tolerance.linear
                }
            )

    private companion object {
        const val NEAREST_STEPS = 8
        const val EXTREME_SAMPLES = 32
        const val PROBES = 2
    }
}
