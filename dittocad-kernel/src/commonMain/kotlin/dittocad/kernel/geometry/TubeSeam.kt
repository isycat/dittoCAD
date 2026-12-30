package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where two blends of one [radius] meet whose balls both roll on a flat face: their centres run on [first] and [second],
 * lines, circles or ellipses in the plane [frame] (its z towards the face, a radius below it). A ball's section turns in
 * the plane square to its path, which holds z, so at the angle ψ from its other face each blend's surface lies
 * `r sin ψ` above the paths' plane and `r cos ψ` beyond its path, along the path's normal in the plane towards its other
 * face ([firstSide], [secondSide] give that way: +1 where it is z × the path's tangent). The seam is where the two paths
 * moved out so meet, lifted so.
 *
 * It runs from [start], on the face where the paths meet, to [end], where it reaches the paths' plane. Where the paths
 * touch rather than cross, as a full round's path and the path of a fillet that runs on from it smoothly, the two blends
 * touch all across a section there, and neither the angle nor either path's parameter follows the seam evenly from it.
 * The parameter is how far a point lies from [start] along the chord to [end], as a share of the chord: regular all
 * the way, since the seam leaves the face along the paths and reaches their plane square to it.
 */
data class TubeSeam(
    val first: Curve,
    val second: Curve,
    val frame: Frame,
    val radius: Double,
    val firstSide: Double,
    val secondSide: Double,
    val start: Vec3,
    val end: Vec3,
) : Curve {
    override val period: Double? get() = null

    private val chord: Vec3 = end - start
    private val length: Double = chord.length

    /** How far the seam's ends lie apart. */
    val reach: Double get() = length
    private val along: Vec3 = chord / length

    /** Where the seam lies at a parameter: each path's parameter there and the sections' angle. */
    private class At(val t1: Double, val t2: Double, val psi: Double)

    private fun normal(path: Curve, side: Double, t: Double): Vec3 = (frame.z cross path.derivative(t)).normalized() * side

    private fun normalFrom(velocity: Vec3, side: Double): Vec3 = (frame.z cross velocity).normalized() * side

    /** How the normal along [path] turns, per unit of its parameter, from its already-read [velocity]. */
    private fun turningFrom(path: Curve, velocity: Vec3, side: Double, t: Double): Vec3 {
        val speed = velocity.length
        val tangent = velocity / speed
        val bend = bendOf(path, t)
        return (frame.z cross ((bend - tangent * (tangent dot bend)) / speed)) * side
    }

    private fun pointAt(at: At): Vec3 =
        first.point(at.t1) + normal(first, firstSide, at.t1) * (radius * cos(at.psi)) + frame.z * (radius * sin(at.psi))

    /** The two paths moved out by `r cos ψ` apart, in the plane, and the chord's share less [u]. */
    private fun residualVec(at: At, u: Double): Vec3 {
        val cosPsi = cos(at.psi)
        val w = radius * cosPsi
        val p1 = first.point(at.t1)
        val n1 = normal(first, firstSide, at.t1)
        val lifted1 = p1 + n1 * w
        val apart = lifted1 - second.point(at.t2) - normal(second, secondSide, at.t2) * w
        val onSeam = lifted1 + frame.z * (radius * sin(at.psi))
        return Vec3(apart dot frame.x, apart dot frame.y, ((onSeam - start) dot along) - u * length)
    }

    private fun solveAt(at: At, right: Vec3): Vec3? {
        val cosPsi = cos(at.psi)
        val sinPsi = sin(at.psi)
        val w = radius * cosPsi
        val d1 = first.derivative(at.t1)
        val d2 = second.derivative(at.t2)
        val n1 = normalFrom(d1, firstSide)
        val n2 = normalFrom(d2, secondSide)
        val byT1 = d1 + turningFrom(first, d1, firstSide, at.t1) * w
        val byT2 = (d2 + turningFrom(second, d2, secondSide, at.t2) * w) * -1.0
        val byPsi = (n1 - n2) * (-radius * sinPsi)
        val liftByPsi = n1 * (-radius * sinPsi) + frame.z * w
        val col0 = Vec3(byT1 dot frame.x, byT1 dot frame.y, byT1 dot along)
        val col1 = Vec3(byT2 dot frame.x, byT2 dot frame.y, 0.0)
        val col2 = Vec3(byPsi dot frame.x, byPsi dot frame.y, liftByPsi dot along)
        return solve3(col0, col1, col2, right)
    }

    /** How near the paths' moved copies must meet: no nearer than numbers as large as the seam's coordinates tell apart. */
    private val within = SETTLED * maxOf(1.0, length, start.largestComponent)

    private fun settled(from: At, u: Double): At? {
        var at = from
        repeat(NEWTON_STEPS) {
            val res = residualVec(at, u)
            if (abs(res.x) + abs(res.y) + abs(res.z) <= within) return at
            val step = solveAt(at, Vec3(-res.x, -res.y, -res.z)) ?: return null
            at = At(at.t1 + step.x, at.t2 + step.y, (at.psi + step.z).coerceIn(0.0, PI / 2))
        }
        val finalRes = residualVec(at, u)
        return at.takeIf { abs(finalRes.x) + abs(finalRes.y) + abs(finalRes.z) <= within }
    }

    /** The seam settled at evenly spread parameters, each from the last, from [start] where the paths meet. */
    private val samples: List<At> by lazy {
        val begin = touching(first, second, frame, start)
        (1..SAMPLES).runningFold(begin) { at, i ->
            settled(at, i.toDouble() / SAMPLES) ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "two blends' seam could not be followed from where they meet",
                listOf(start, end),
            )
        }
    }

    private fun at(u: Double): At {
        val near = samples[(u.coerceIn(0.0, 1.0) * SAMPLES).let { kotlin.math.round(it).toInt() }]
        return settled(near, u) ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "two blends' seam could not be followed", listOf(start, end))
    }

    override fun point(t: Double): Vec3 = pointAt(at(t))

    /** The seam's rate along the chord's share, from how its parameters move to keep the paths met. */
    override fun derivative(t: Double): Vec3 {
        val at = at(t)
        val move = solveAt(at, Vec3(0.0, 0.0, length)) ?: return chord
        val w = radius * cos(at.psi)
        val d1 = first.derivative(at.t1)
        val n1 = normalFrom(d1, firstSide)
        return (d1 + turningFrom(first, d1, firstSide, at.t1) * w) * move.x +
            (n1 * (-radius * sin(at.psi)) + frame.z * w) * move.z
    }

    /** The chord's share gives the parameter near enough; a few Newton steps settle it. */
    override fun parameter(p: Vec3): Double {
        var t = (((p - start) dot along) / length).coerceIn(0.0, 1.0)
        repeat(NEAREST_STEPS) {
            val velocity = derivative(t)
            t = (t - ((point(t) - p) dot velocity) / (velocity dot velocity)).coerceIn(0.0, 1.0)
        }
        return t
    }

    override fun transformed(transform: Transform) = TubeSeam(
        first.transformed(transform),
        second.transformed(transform),
        frame.transformedKeepingZ(transform),
        radius,
        firstSide * (if (transform.reflects) -1.0 else 1.0),
        secondSide * (if (transform.reflects) -1.0 else 1.0),
        transform.point(start),
        transform.point(end),
    )

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread parameters. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = OfNumber { t -> derivative(t) dot axis }
        val found = mutableListOf<Double>()
        var prevT = 0.0
        var prevR = rate(prevT)
        for (i in 1..SAMPLES) {
            val t = i.toDouble() / SAMPLES
            val r = rate(t)
            if ((prevR <= 0.0) != (r <= 0.0)) found.add(monotoneRoot(rate, prevT, t, prevR, r))
            prevT = t
            prevR = r
        }
        return found
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is TubeSeam &&
                List(PROBES + 1) { it.toDouble() / PROBES }.all {
                    other.point(other.parameter(point(it))).distanceTo(point(it)) <= tolerance.linear
                }
            )

    companion object {
        private const val NEWTON_STEPS = 24
        private const val NEAREST_STEPS = 8
        private const val SAMPLES = 16
        private const val PROBES = 2

        /** How near the paths' moved copies must meet, per millimetre of the seam's chord or of how far out it lies, to count as met. */
        private const val SETTLED = 1e-12

        /**
         * Where [first] and [second], paths in the plane of [frame], come nearest each other near [near]: where they
         * touch or cross. Lifted a radius, it is where the blends' contacts on the face meet, and the seam's start.
         */
        private fun touching(first: Curve, second: Curve, frame: Frame, near: Vec3): At {
            val (t1, t2) = meeting(first, second, frame.z, first.parameter(near), second.parameter(near)) ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "two blends' paths do not come together where their seam would start",
                listOf(near),
            )
            return At(t1, t2, PI / 2)
        }

        /**
         * Where [first] and [second], paths in a plane square to [up], meet near the parameters [t1] and [t2]: where they
         * touch, their tangents one way and the second's point square across from the first's, or else where they cross.
         * Where they touch, their nearest points are found no better than the square root of what they are known to,
         * and a touching is found where the tangents turn level, which they do at different rates. Null where they
         * neither touch nor cross there.
         */
        fun meeting(
            first: Curve,
            second: Curve,
            up: Vec3,
            t1: Double,
            t2: Double,
            tolerance: Tolerance = Tolerance.DEFAULT,
        ): Pair<Double, Double>? {
            val met = { at: Pair<Double, Double>? ->
                at?.takeIf { (a, b) -> first.point(a).distanceTo(second.point(b)) <= tolerance.linear }
            }
            return met(touch(first, second, up, t1, t2)) ?: met(nearest(first, second, t1, t2))
        }

        private fun touch(first: Curve, second: Curve, up: Vec3, t1: Double, t2: Double): Pair<Double, Double>? {
            var a = t1
            var b = t2
            repeat(NEWTON_STEPS) {
                val apart = second.point(b) - first.point(a)
                val d1 = first.derivative(a)
                val d2 = second.derivative(b)
                val s1 = bendOf(first, a)
                val s2 = bendOf(second, b)
                val f = apart dot d1
                val g = (d1 cross d2) dot up
                val fa = -(d1 dot d1) + (apart dot s1)
                val fb = d2 dot d1
                val ga = (s1 cross d2) dot up
                val gb = (d1 cross s2) dot up
                val det = fa * gb - fb * ga
                if (abs(det) < Double.MIN_VALUE) return null
                a -= (f * gb - fb * g) / det
                b -= (fa * g - ga * f) / det
            }
            return a to b
        }

        /**
         * The parameters at which [first] and [second] come nearest each other, from [t1] and [t2]: where the line
         * between them is square to both. Regular where the paths touch with different bends, or cross.
         */
        fun nearest(first: Curve, second: Curve, t1: Double, t2: Double): Pair<Double, Double>? {
            var a = t1
            var b = t2
            repeat(NEWTON_STEPS) {
                val apart = first.point(a) - second.point(b)
                val d1 = first.derivative(a)
                val d2 = second.derivative(b)
                val s1 = bendOf(first, a)
                val s2 = bendOf(second, b)
                val f = apart dot d1
                val g = apart dot d2
                val faa = (d1 dot d1) + (apart dot s1)
                val fab = -(d2 dot d1)
                val gaa = d1 dot d2
                val gbb = -(d2 dot d2) + (apart dot s2)
                val det = faa * gbb - fab * gaa
                if (abs(det) < Double.MIN_VALUE) return null
                a -= (f * gbb - fab * g) / det
                b -= (faa * g - gaa * f) / det
            }
            return a to b
        }

        /** The second derivative of a path the seam's balls roll along. */
        private fun bendOf(path: Curve, t: Double): Vec3 = when (path) {
            is Line -> Vec3.ZERO
            is Circle -> path.frame.origin - path.point(t)
            is Ellipse -> path.frame.origin - path.point(t)
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a seam of blends whose balls run along a ${path::class.simpleName} is not built yet",
            )
        }

        /** The solution of the 3 × 3 system with columns [a], [b], [c] and [right]; null where it is singular. */
        private fun solve3(a: Vec3, b: Vec3, c: Vec3, right: Vec3): Vec3? {
            val bcx = b.y * c.z - b.z * c.y
            val bcy = b.z * c.x - b.x * c.z
            val bcz = b.x * c.y - b.y * c.x
            val det = a.x * bcx + a.y * bcy + a.z * bcz
            if (abs(det) < Double.MIN_VALUE) return null
            val rcx = right.y * c.z - right.z * c.y
            val rcy = right.z * c.x - right.x * c.z
            val rcz = right.x * c.y - right.y * c.x
            val brx = b.y * right.z - b.z * right.y
            val bry = b.z * right.x - b.x * right.z
            val brz = b.x * right.y - b.y * right.x
            return Vec3(
                (right.x * bcx + right.y * bcy + right.z * bcz) / det,
                (a.x * rcx + a.y * rcy + a.z * rcz) / det,
                (a.x * brx + a.y * bry + a.z * brz) / det,
            )
        }
    }
}
