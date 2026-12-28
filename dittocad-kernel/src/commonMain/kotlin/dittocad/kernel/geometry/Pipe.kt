package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The surface a ball of [radius] sweeps as its centre runs along [spine]: the circles of that radius round the spine in
 * its normal planes. u is the spine's parameter; v the angle round it from the direction towards the nearest point of
 * [reference], the face the ball rolls on, turning about the spine's direction, wrapping at [seam]. The natural normal
 * points away from the spine. A rolling-ball fillet whose centre path is no line or circle sweeps one.
 *
 * With a [rate], the ball's radius is [radius] + [rate]·u and the surface is the balls' envelope, a canal surface: each
 * ball touches it along a circle tilted back along the spine, where the direction out from the centre makes −r'/|c'|
 * with the spine's direction; v is then measured from the reference's direction square to the spine. With a [law]
 * instead, the radius follows it, as where a fillet's radius eases down to a smaller round's at a corner.
 */
data class Pipe(
    val spine: Curve,
    val radius: Double,
    val reference: Surface,
    val seam: Double,
    val rate: Double = 0.0,
    val law: Easing? = null,
) : Surface {
    /** Whether the ball's radius changes along the spine, which makes the surface the balls' envelope. */
    val varies: Boolean get() = rate != 0.0 || law != null

    init {
        if (varies && spine !is ConicalSpiral && spine !is EasedSpine) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "fillets of varying radius round this path are not built yet", listOf(spine.point(0.0)))
        }
    }

    override val periodU: Double? get() = spine.period

    override val periodV: Double get() = TWO_PI

    /**
     * For a canal whose radius follows a [law] along an [EasedSpine]: a bound on its principal curvatures within [reach]
     * of [p], the largest found on a grid over its span and all the way round, by its fundamental forms, among the grid's
     * points within that reach and a grid step more, taken a quarter again. The law and the spine are smooth and the grid
     * a fraction of their easing apart, so nothing between its points bends much more. Far round from the blend, where
     * the balls' centres bend towards, the canal may fold over itself, inside the balls; no face lies there, and a bound
     * taken only near where it is asked keeps that fold from bounding the rest.
     */
    internal fun easedCurvature(p: Vec3, reach: Double): Double {
        val within = reach + gridStep
        // Only the rings whose box comes within reach are looked through: a bound is asked of every cell a trace covers.
        // A ring wholly within reach gives its own greatest, and its points are not looked at one by one.
        val near = curvatureGrid.filter { it.box.contains(p, within) }.map { ring ->
            if (ring.box.corners.all { it.distanceTo(p) <= within }) {
                ring.greatest
            } else {
                ring.points.filter { (at, _) -> at.distanceTo(p) <= within }.maxOfOrNull { it.second } ?: 0.0
            }
        }
        return (near.maxOrNull() ?: 0.0) * CURVATURE_MARGIN
    }

    /** One ring of the grid, all the way round at one place along the span: its points with their curvatures, its box and greatest. */
    private class GridRing(val points: List<Pair<Vec3, Double>>) {
        val box: Aabb = Aabb.of(points.map { it.first })
        val greatest: Double = points.maxOf { it.second }
    }

    private val curvatureGrid: List<GridRing> by lazy {
        val span = (spine as EasedSpine).span
        val step = (span.endInclusive - span.start) / CURVATURE_STEPS_U
        (0..CURVATURE_STEPS_U).map { i ->
            GridRing(
                (0 until CURVATURE_STEPS_V).map { j ->
                    Vec2(span.start + step * i, TWO_PI * j / CURVATURE_STEPS_V).let { uv -> point(uv) to principal(uv, step / 2) }
                },
            )
        }
    }

    /** How far apart neighbouring points of the grid lie, at most. */
    private val gridStep: Double by lazy {
        val span = (spine as EasedSpine).span
        val along = (spine as EasedSpine).greatestSpeed * (span.endInclusive - span.start) / CURVATURE_STEPS_U
        along + TWO_PI * (law?.largest ?: radius) / CURVATURE_STEPS_V
    }

    /** The larger principal curvature's size at [uv], the second derivatives taken by differences [h] apart along u. */
    private fun principal(uv: Vec2, h: Double): Double {
        val (du, dv) = derivatives(uv)
        val angle = CURVATURE_ANGLE_STEP
        val (duPlus, dvPlus) = derivatives(Vec2(uv.x + h, uv.y))
        val (duMinus, dvMinus) = derivatives(Vec2(uv.x - h, uv.y))
        val (_, dvRound) = derivatives(Vec2(uv.x, uv.y + angle))
        val (_, dvBack) = derivatives(Vec2(uv.x, uv.y - angle))
        // Where the ball's circle folds on to the spine's centre of turning, as a ball no smaller than the curve it
        // rolls round does, the tube comes to a point and has no normal: the point bounds nothing, its neighbours do.
        val across = du cross dv
        if (across.length <= FOLDED * du.length * dv.length) return 0.0
        val normal = across.normalized()
        val (e, f, g) = Triple(du dot du, du dot dv, dv dot dv)
        val l = ((duPlus - duMinus) / (2 * h)) dot normal
        val m = ((dvPlus - dvMinus) / (2 * h)) dot normal
        val n = ((dvRound - dvBack) / (2 * angle)) dot normal
        val area = e * g - f * f
        val mean = (e * n - 2 * f * m + g * l) / (2 * area)
        val gauss = (l * n - m * m) / area
        return abs(mean) + sqrt(maxOf(mean * mean - gauss, 0.0))
    }

    /** The ball's radius at [u]. */
    fun radiusAt(u: Double): Double = law?.value(u) ?: (radius + rate * u)

    /** How fast the ball's radius changes at [u], and how that changes. */
    private fun rateAt(u: Double): Double = law?.rate(u) ?: rate

    private fun bendAt(u: Double): Double = law?.bend(u) ?: 0.0

    /**
     * The frame round the spine at [u]: its centre and velocity, the direction towards the reference and the one a right
     * angle on, and how fast those two turn along the spine. How they turn asks the reference's bend and the spine's,
     * which along a curve where two offsets cross are each measured from a search on both: a point or a normal does not
     * need them, and they are found only when asked.
     */
    private class Ring(val centre: Vec3, val velocity: Vec3, val toward: Vec3, val across: Vec3, turns: () -> Pair<Vec3, Vec3>) {
        private val turned by lazy(LazyThreadSafetyMode.PUBLICATION, turns)
        val turnToward: Vec3 get() = turned.first
        val turnAcross: Vec3 get() = turned.second
    }

    /** The last ring asked for, at its u: a point and its derivatives are asked at the same u in turn. */
    private var lastRing: Pair<Double, Ring>? = null

    private fun ring(u: Double): Ring = lastRing?.takeIf { it.first == u }?.second ?: freshRing(u).also { lastRing = u to it }

    /** The spine's velocity at [u] on a constant-radius pipe, without evaluating curvature or frame turning. */
    internal fun velocityAt(u: Double): Vec3 = ring(u).velocity

    private fun freshRing(u: Double): Ring {
        val centre = spine.point(u)
        val velocity = spine.derivative(u)
        val tangent = velocity.normalized()
        val side = if (reference.signedDistance(centre) > 0.0) -1.0 else 1.0
        // The reference's gradient made square to the spine: its nearest point to the centre may lie on another sheet
        // than the one the spine keeps its distance from, and the ring is the circle square to the spine all the same.
        val gradient = reference.gradient(centre) * side
        val along = gradient dot tangent
        val square = gradient - tangent * along
        val toward = square.normalized()
        val across = toward cross tangent
        return Ring(centre, velocity, toward, across) {
            val turnGradient = reference.hessian(centre) * velocity * side
            val turnTangent = spine.curvature(u) * velocity.length
            val turnSquare = turnGradient - tangent * ((turnGradient dot tangent) + (gradient dot turnTangent)) - turnTangent * along
            val turnToward = (turnSquare - toward * (turnSquare dot toward)) / square.length
            turnToward to (turnToward cross tangent) + (toward cross turnTangent)
        }
    }

    /**
     * How sharply a pipe of one radius bends at [p], a point of it: round its ball, or along its spine, whose bend
     * towards [p] the radius draws in and away from it draws out; without bound where the pipe folds there.
     */
    internal fun bendAt(p: Vec3): Double {
        val u = spine.parameter(p)
        val towards = spine.curvature(u) dot (p - spine.point(u)).normalized()
        val left = 1.0 - radius * towards
        return if (left <= 0.0) Double.POSITIVE_INFINITY else maxOf(1.0 / radius, abs(towards) / left)
    }

    override fun point(uv: Vec2): Vec3 = if (!varies) {
        ring(uv.x).let { it.centre + (it.toward * cos(uv.y) + it.across * sin(uv.y)) * radius }
    } else {
        canal(uv.x).let { it.centre + it.out(uv.y) * radiusAt(uv.x) }
    }

    override fun normal(uv: Vec2): Vec3 = if (!varies) {
        ring(uv.x).let { it.toward * cos(uv.y) + it.across * sin(uv.y) }
    } else {
        canal(uv.x).out(uv.y)
    }

    override fun parameters(p: Vec3): Vec2 = if (!varies) {
        onRing(spine.parameter(p), p)
    } else {
        val u = generator(p)
        canal(u).let { aroundFrom(u, p - spine.point(u), it.toward, it.across) }
    }

    /**
     * How the points of [curve] are read in this surface's parameters, where [curve] is the foot of this very spine on a
     * surface: the point at a parameter lies square across from the spine's point there, on its ring, so no search along
     * the spine finds it. Only round a traced spine, whose search is the one worth sparing and whose parameter comes back
     * on the turn it is read on; null elsewhere, and for a canal, whose ball through a point is not the one centred
     * square across from it.
     */
    internal fun ringAlong(curve: Curve): ((t: Double, p: Vec3) -> Vec2)? {
        val traced = (spine as? IntersectionCurve)?.takeIf { !varies } ?: return null
        if (curve !is ContactCurve || !traced.runsAs(curve.spine)) return null
        return { t, p -> onRing(traced.period?.let { wrapped(t, 0.0, it) } ?: t, p) }
    }

    private fun onRing(u: Double, p: Vec3): Vec2 = ring(u).let { aroundFrom(u, p - it.centre, it.toward, it.across) }

    private fun aroundFrom(u: Double, offset: Vec3, toward: Vec3, across: Vec3) =
        Vec2(u, wrapped(atan2(offset dot across, offset dot toward), seam, TWO_PI))

    /**
     * For a canal: the ball whose circle passes through [p], where (p − c)·c' = −r·r', by Newton's method from the nearest
     * centre; along an eased spine from the least of |p − c|² − r² over its balls, where that holds, then by Newton's method.
     */
    private fun generator(p: Vec3): Double = generated.firstOrNull { it.first == p }?.second
        ?: freshGenerator(p).also { generated = (listOf(p to it) + generated).take(REMEMBERED) }

    private fun nearestBall(p: Vec3): Double = nearest.firstOrNull { it.first == p }?.second
        ?: freshNearestBall(p).also { nearest = (listOf(p to it) + nearest).take(REMEMBERED) }

    /**
     * The last points a canal's ball was found for, each way, with it: a point's distance, its parameters and its normal
     * are asked in turn of one point, and each search runs along the whole spine.
     */
    private var generated: List<Pair<Vec3, Double>> = emptyList()
    private var nearest: List<Pair<Vec3, Double>> = emptyList()

    private fun freshGenerator(p: Vec3): Double {
        // A least value is found only to the square root of the precision it is told to, so Newton's method closes in from there.
        val start = least { u -> spine.point(u).distanceTo(p).let { it * it } - radiusAt(u).let { it * it } } ?: spine.parameter(p)
        return (0 until CANAL_STEPS).fold(start) { u, _ ->
            val offset = p - spine.point(u)
            val velocity = spine.derivative(u)
            val rate = rateAt(u)
            val miss = (offset dot velocity) + radiusAt(u) * rate
            val slope = (offset dot acceleration(u)) - (velocity dot velocity) + rate * rate + radiusAt(u) * bendAt(u)
            val next = u - miss / slope
            if (next.isFinite()) next else u
        }
    }

    /** For a canal: the ball nearest [p] past its own radius, where (p − c)·c' = −r'·|p − c|, by Newton's method. */
    private fun freshNearestBall(p: Vec3): Double =
        (0 until CANAL_STEPS).fold(least { u -> spine.point(u).distanceTo(p) - radiusAt(u) } ?: spine.parameter(p)) { u, _ ->
            val offset = p - spine.point(u)
            val velocity = spine.derivative(u)
            val distance = offset.length
            // A point at a ball's centre is nearest that ball, as at a canal's end where its balls have run out to nothing.
            if (distance == 0.0) return@fold u
            val along = offset dot velocity
            val rate = rateAt(u)
            val slope = (offset dot acceleration(u)) - (velocity dot velocity) + bendAt(u) * distance - rate * along / distance
            val next = u - (along + rate * distance) / slope
            if (next.isFinite()) next else u
        }

    /**
     * Along an eased spine, where [measure] of the balls is least: found among samples on and a span's length
     * past either end of its span, where the size holds, then closed in on by golden sections either side of each sample
     * less than its neighbours, the least of those kept. Where the balls' circles do not keep apart all round the canal,
     * a point on its far side has two such: the ball whose circle it lies on, and another a few samples off that it
     * lies just outside, whose sample may come out the lesser before either is closed in on. Less at the first or last
     * sample, it is least further out, where the size holds: Newton's method finds it there, as along a pipe.
     * Newton's method from the nearest centre may run, from a point across the canal from it, to a ball on the wrong
     * side of the one it lies on. Null along any other spine.
     */
    private fun least(measure: (Double) -> Double): Double? {
        val eased = spine as? EasedSpine ?: return null
        val length = eased.span.endInclusive - eased.span.start
        val step = 3 * length / START_SAMPLES
        val samples = (0..START_SAMPLES).map { eased.span.start - length + step * it }
        val values = samples.map(measure)
        // Each sample less than both beside it is closed in on: two may come near alike, the lesser only once closed in on.
        val dips = (1 until START_SAMPLES).filter { values[it] <= values[it - 1] && values[it] <= values[it + 1] }.map { index ->
            // Each section keeps one of its two inner points, asked once; Newton's method closes in from where they stop.
            var (low, high) = samples[index] - step to samples[index] + step
            var (a, b) = high - (high - low) * GOLDEN to low + (high - low) * GOLDEN
            var (atA, atB) = measure(a) to measure(b)
            repeat(GOLDEN_STEPS) {
                if (atA < atB) {
                    high = b
                    b = a
                    atB = atA
                    a = high - (high - low) * GOLDEN
                    atA = measure(a)
                } else {
                    low = a
                    a = b
                    atA = atB
                    b = low + (high - low) * GOLDEN
                    atB = measure(b)
                }
            }
            ((low + high) / 2).let { it to measure(it) }
        }
        val best = dips.minByOrNull { it.second } ?: return null
        // Less at the last sample either way, it is least further on, where the size holds and the canal is a pipe.
        return best.first.takeIf { best.second <= minOf(values.first(), values.last()) }
    }

    /** The spine's second derivative: a spiral's own, and for a curve run at a steady speed its curvature times the speed squared. */
    private fun acceleration(u: Double): Vec3 = when (val path = spine) {
        is ConicalSpiral -> path.secondDerivative(u)
        is EasedSpine -> path.secondDerivative(u)
        else -> spine.curvature(u) * spine.derivative(u).let { it dot it }
    }

    override fun signedDistance(p: Vec3): Double = if (!varies) {
        p.distanceTo(centreFor(p)) - radius
    } else {
        nearestBall(p).let { p.distanceTo(spine.point(it)) - radiusAt(it) }
    }

    /**
     * The centre of the ball nearest [p]: its spine's nearest point, or past the end of an open traced spine, that end
     * carried straight on along its tangent to [p]'s plane square to it. Out there the pipe runs on as the cylinder its
     * end's circle sweeps, as its normals there say ([normal] at the end's circle), the way a B-spline runs on along its
     * slope past its side: the ball about the end alone would give each point a distance its normal does not follow.
     */
    internal fun centreFor(p: Vec3): Vec3 {
        val t = spine.parameter(p)
        val end = spine.point(t)
        return pastEnd(t)?.let { way -> end + way * maxOf((p - end) dot way, 0.0) } ?: end
    }

    /** The ends of an open traced spine, each with its unit tangent out of it: none elsewhere. */
    private val runsOn: List<Pair<Vec3, Vec3>> by lazy {
        val open = (spine as? IntersectionCurve)?.takeIf { it.period == null } ?: return@lazy emptyList()
        listOf(0.0, open.trace.lengths.last()).mapNotNull { t -> pastEnd(t)?.let { spine.point(t) to it } }
    }

    /**
     * Whether the pipe is certain to keep clear of the ball of [within] about [p], told from its traced spine's chords
     * alone: the spine keeps within its error bound of them, and past its ends to its tangents there. False where they
     * do not tell, and where the spine is not traced: its foot from [p] is then to be found ([signedDistance]), at many
     * times the cost.
     */
    internal fun clearOf(p: Vec3, within: Double): Boolean {
        val path = (spine as? IntersectionCurve)?.takeIf { !varies } ?: return false
        val off = path.trace.chordsDistance(p)
        if (off + path.errorBound < radius - within) return true
        return off - path.errorBound > radius + within && runsOn.all { (end, way) ->
            val along = (p - end) dot way
            along <= 0.0 || (p - end - way * along).length > radius + within
        }
    }

    /** How far [p] lies past the end of an open traced spine, along its tangent there: nothing elsewhere. */
    internal fun pastSpine(p: Vec3): Double = if (varies) {
        0.0
    } else {
        val t = spine.parameter(p)
        pastEnd(t)?.let { maxOf((p - spine.point(t)) dot it, 0.0) } ?: 0.0
    }

    /** The unit tangent out of an open traced spine at [t], where [t] is one of its ends: null elsewhere. */
    private fun pastEnd(t: Double): Vec3? = (spine as? IntersectionCurve)?.takeIf { it.period == null }?.let { curve ->
        when (t) {
            0.0 -> -curve.derivative(t).normalized()
            curve.trace.lengths.last() -> curve.derivative(t).normalized()
            else -> null
        }
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> {
        if (varies) return canalDerivatives(uv)
        val ring = ring(uv.x)
        val (c, s) = cos(uv.y) to sin(uv.y)
        return ring.velocity + (ring.turnToward * c + ring.turnAcross * s) * radius to (ring.across * c - ring.toward * s) * radius
    }

    /** The circle round the spine at u = [level], measured by its angle; the plane meets the pipe elsewhere too, beyond its reach. */
    override fun scan(level: Double): Scan {
        val centre = if (!varies) {
            spine.point(level)
        } else {
            canal(level).let { it.centre + it.velocity.normalized() * (-radiusAt(level) * it.lean) }
        }
        return Scan(centre, spine.derivative(level).normalized(), null, { parameters(it).y }, radiusAt(level) * SCAN_REACH) { v ->
            point(Vec2(level, v))
        }
    }

    /**
     * A canal's frame at [u]: the centre and the spine's velocity, the reference's direction square to the spine and the
     * one a right angle on, how far the circle leans back along the spine (the sine σ = r'/|c'|) and how each turns, found only when asked, as a [Ring]'s.
     */
    private class Canal(val centre: Vec3, val velocity: Vec3, val toward: Vec3, val across: Vec3, val lean: Double, turning: () -> Turns) {
        private val turns by lazy(LazyThreadSafetyMode.PUBLICATION, turning)
        private val tangent = velocity.normalized()
        private val upright = sqrt(1.0 - lean * lean)

        /** The direction from the centre to the circle's point at angle [v]: the surface's normal there. */
        fun out(v: Double): Vec3 = tangent * -lean + (toward * cos(v) + across * sin(v)) * upright

        /** How [out] turns as u moves. */
        fun outRate(v: Double): Vec3 {
            val uprightRate = -lean * turns.lean / upright
            return turns.tangent * -lean - tangent * turns.lean + (toward * cos(v) + across * sin(v)) * uprightRate +
                (turns.toward * cos(v) + turns.across * sin(v)) * upright
        }
    }

    /** How a canal's tangent, reference directions and lean turn per unit of u. */
    private class Turns(val tangent: Vec3, val toward: Vec3, val across: Vec3, val lean: Double)

    /** The last canal frame asked for, at its u. */
    private var lastCanal: Pair<Double, Canal>? = null

    private fun canal(u: Double): Canal = lastCanal?.takeIf { it.first == u }?.second ?: freshCanal(u).also { lastCanal = u to it }

    private fun freshCanal(u: Double): Canal {
        val centre = spine.point(u)
        val velocity = spine.derivative(u)
        val speed = velocity.length
        val tangent = velocity / speed
        val side = if (reference.signedDistance(centre) > 0.0) -1.0 else 1.0
        val gradient = reference.gradient(centre) * side
        val square = gradient - tangent * (gradient dot tangent)
        val squareLength = square.length
        val parallel = squareLength <= Tolerance.DEFAULT.angular
        val toward = if (parallel) tangent.anyPerpendicular() else square / squareLength
        val across = toward cross tangent
        val lean = rateAt(u) / speed
        return Canal(centre, velocity, toward, across, lean) {
            val acceleration = acceleration(u)
            val tangentRate = (acceleration - tangent * (acceleration dot tangent)) / speed
            val towardRate = if (parallel) {
                tangent * -(toward dot tangentRate)
            } else {
                val gradientRate = reference.hessian(centre) * velocity * side
                val squareRate = gradientRate -
                    tangent * ((gradientRate dot tangent) + (gradient dot tangentRate)) -
                    tangentRate * (gradient dot tangent)
                (squareRate - toward * (toward dot squareRate)) / squareLength
            }
            val acrossRate = (towardRate cross tangent) + (toward cross tangentRate)
            val leanRate = bendAt(u) / speed - lean * (velocity dot acceleration) / (speed * speed)
            Turns(tangentRate, towardRate, acrossRate, leanRate)
        }
    }

    private fun canalDerivatives(uv: Vec2): Pair<Vec3, Vec3> {
        val canal = canal(uv.x)
        val r = radiusAt(uv.x)
        val out = canal.out(uv.y)
        val round = canal.toward * -sin(uv.y) + canal.across * cos(uv.y)
        return canal.velocity + out * rateAt(uv.x) + canal.outRate(uv.y) * r to round * (r * sqrt(1.0 - canal.lean * canal.lean))
    }

    override fun scanLevel(uv: Vec2): Double = uv.x

    // A reflection runs v the other way round the spine, so the seam moves to where its points went.
    override fun transformed(transform: Transform) = Pipe(
        spine.transformed(transform),
        radius,
        reference.transformed(transform),
        if (transform.reflects) -seam - TWO_PI else seam,
        rate,
        law,
    )

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Pipe &&
        abs(radius - other.radius) <= tolerance.linear && rate == other.rate && law == other.law &&
        abs(signedDistance(at)) <= tolerance.linear &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        spine.coincidesWith(other.spine, tolerance)

    private companion object {
        const val CURVATURE_STEPS_U = 64
        const val START_SAMPLES = 96
        const val GOLDEN_STEPS = 24
        const val REMEMBERED = 2
        const val GOLDEN = 0.6180339887498949
        const val CURVATURE_STEPS_V = 32
        const val CURVATURE_MARGIN = 1.25
        const val CURVATURE_ANGLE_STEP = 1e-4

        /** How small a share of its two rates the tube's normal may be where it comes to a point. */
        const val FOLDED = 1e-9

        const val SCAN_REACH = 2.0
        const val CANAL_STEPS = 8
    }
}

/**
 * Whether a ball of [radius] about [centre] lies clear of this surface, told by its signed distance where that changes
 * by no more than the point moves, as a plane's, cylinder's, sphere's and torus's does; false where that is not known,
 * as on a cone, whose distance is measured to one of its two halves.
 */
private fun Surface.clearOfBall(centre: Vec3, radius: Double): Boolean = when (this) {
    is Plane, is Cylinder, is Sphere, is Torus -> abs(signedDistance(centre)) > radius
    else -> false
}

/**
 * The centre of a ball of this pipe about a knot of its traced spine between the spine's ends that lies clear of
 * [surface], as its signed distance proves ([clearOfBall]): every ring there lies off it, so no one curve where the two
 * meet runs from the ring at one end of the spine to the ring at the other. Null where no knot's ball is proven clear.
 */
internal fun Pipe.ballClearOf(surface: Surface, tolerance: Tolerance): Vec3? {
    val traced = spine as? IntersectionCurve ?: return null
    if (varies) return null
    val reach = radius + traced.errorBound + tolerance.linear
    return traced.trace.points.drop(1).dropLast(1).firstOrNull { surface.clearOfBall(it, reach) }
}

/**
 * Where a ball rolling with its centre on [spine] touches [surface]: the nearest point of the surface to each point of
 * the spine, which lies the ball's radius off it, a fixed distance unless the radius runs along the spine. The
 * parameter is the spine's.
 */
class ContactCurve internal constructor(val spine: Curve, val surface: Surface) : Curve {
    private fun offset(t: Double): Double = surface.signedDistance(spine.point(t))

    override val period: Double? get() = spine.period

    override fun point(t: Double): Vec3 = spine.point(t).let { it - surface.gradient(it) * surface.signedDistance(it) }

    /** The nearest-point map moves a point by the tangent part of its motion, less the offset's turning. */
    override fun derivative(t: Double): Vec3 {
        val centre = spine.point(t)
        val velocity = spine.derivative(t)
        val normal = surface.gradient(centre)
        return velocity - normal * (normal dot velocity) - surface.hessian(centre) * velocity * surface.signedDistance(centre)
    }

    override fun parameter(p: Vec3): Double {
        val g = surface.gradient(p)
        var t = spine.parameter(p)
        var lastOffset = Double.NaN
        for (step in 0 until PARAMETER_STEPS) {
            val d = offset(t)
            if (d == lastOffset) break
            lastOffset = d
            val next = spine.parameter(p + g * d)
            if (next == t) break
            t = next
        }
        return t
    }

    /** One-step seed along the normal from [p], enough to start a Newton search on a surface carrying this contact. */
    internal fun roughParameter(p: Vec3): Double {
        val t = spine.parameter(p)
        return spine.parameter(p + surface.gradient(p) * offset(t))
    }

    override fun transformed(transform: Transform) = ContactCurve(spine.transformed(transform), surface.transformed(transform))

    override fun extremes(axis: Vec3): List<Double> = extremesOver(axis, pieces())

    /**
     * Over a stretch only its pieces between [from] and [to] are bounded: past the edge on it the path may run on where
     * a ball as large as the surface is sharp would not fit, as round a traced centre path, one through a point where
     * the faces' offsets touch, or a contact on a face lifted past its hollow, and its turn there has no bound.
     */
    override fun extremes(axis: Vec3, from: Double, to: Double): List<Double> {
        if (from == to) return emptyList()
        val (low, high) = minOf(from, to) to maxOf(from, to)
        return extremesOver(axis, pieces(low to high)).filter { it > low && it < high }
    }

    /**
     * Along every axis over one stretch the search halves the same pieces at the same parameters, and a piece's end is
     * the next one's start: each tangent, a Newton search along a traced spine, is measured once for all of them.
     */
    override fun extremes(axes: List<Vec3>, from: Double, to: Double): List<Double> {
        if (from == to) return emptyList()
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val tangents = tangentsMeasured()
        val pieces = pieces(low to high)
        return axes.flatMap { axis -> extremesOver(axis, pieces, tangents) }.filter { it > low && it < high }
    }

    /** Of its extremes over a stretch, those that may reach past every point of it found yet ([ContactReach]). */
    override fun outermost(axes: List<Vec3>, from: Double, to: Double): List<Double> {
        if (from == to) return emptyList()
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val reach by lazy { ContactReach(::point, tangentsMeasured(), ::chordTurn) }
        val pieces by lazy { pieces(low to high) }
        val direct = ContactProjection(surface, spine, low, high)
        return axes.flatMap { axis -> direct.along(axis) ?: reach.along(axis, pieces) }.filter { it > low && it < high }
    }

    /**
     * The parameters between [from] and [to] where a plane of [normal], [offset] its signed distance, may be crossed:
     * the ends of each stretch that reaches near the plane and where the contact turns back along [normal] within it.
     * A stretch strays from its chord by no more than [Stretch.stray], so one whose ends lie further than that to one
     * side keeps to that side and is not searched.
     */
    internal fun stopsAcross(normal: Vec3, offset: (Vec3) -> Double, from: Double, to: Double): List<Double> {
        if (from >= to) return emptyList()
        val tangent = tangentsMeasured()
        val rate = { t: Double -> tangent(t) dot normal }
        val scale = normal.length
        return stretches(from to to).flatMap { piece ->
            val (before, after) = offset(piece.start) to offset(piece.end)
            val stray = piece.stray * scale
            if (minOf(before, after) > stray || maxOf(before, after) < -stray) {
                emptyList()
            } else {
                listOf(piece.from) +
                    rootsOfRate(piece.from to rate(piece.from), piece.to to rate(piece.to), piece.bend, turn = ::chordTurn, rate = rate) +
                    piece.to
            }
        }.filter { it > from && it < to }.distinct().sorted()
    }

    /**
     * A stretch of the contact from [from] to [to], whose points there are [start] and [end], its tangent turning by at
     * most [bend]: within [PIECE_BEND] it strays from its chord by no more than its bend times its arc over eight; past
     * it, as a stretch no longer than the tolerance may stay, it may stray anywhere.
     */
    private class Stretch(val from: Double, val to: Double, val bend: Double, val start: Vec3, val end: Vec3) {
        val stray: Double =
            if (bend <= PIECE_BEND) bend * start.distanceTo(end) * ARC_PER_CHORD / 8 else Double.POSITIVE_INFINITY
    }

    /**
     * The [pieces] over a span, each halved, bounded anew, until it turns within [PIECE_BEND] or is no longer than the
     * tolerance: the same for every plane, so worked out once for the last few spans asked.
     */
    private fun stretches(over: Pair<Double, Double>): List<Stretch> = split.firstOrNull { it.first == over }?.second
        ?: pieces(over).flatMap { (from, to, bend) -> halvedTill(Stretch(from, to, bend, point(from), point(to))) }.also { found ->
            split = (listOf(over to found) + split).take(PIECES_KEPT)
        }

    private fun halvedTill(stretch: Stretch): List<Stretch> {
        val middle = (stretch.from + stretch.to) / 2
        val done = stretch.bend <= PIECE_BEND || stretch.start.distanceTo(stretch.end) <= Tolerance.DEFAULT.linear
        if (done || middle == stretch.from || middle == stretch.to) {
            return listOf(stretch)
        }
        val at = point(middle)
        return halvedTill(Stretch(stretch.from, middle, bendOver(stretch.from, middle), stretch.start, at)) +
            halvedTill(Stretch(middle, stretch.to, bendOver(middle, stretch.to), at, stretch.end))
    }

    // The stretches of the last few spans asked: an edge's own span is asked again by every scan across its face.
    @Volatile
    private var split: List<Pair<Pair<Double, Double>, List<Stretch>>> = emptyList()

    private fun extremesOver(
        axis: Vec3,
        pieces: List<Triple<Double, Double, Double>>,
        tangent: (Double) -> Vec3 = tangentsMeasured(),
    ): List<Double> = pieces.flatMap { (from, to, bend) ->
        val rate = { t: Double -> tangent(t) dot axis }
        rootsOfRate(from to rate(from), to to rate(to), bend, turn = ::chordTurn, rate = rate)
    }

    /** The unit tangent at a parameter, measured the first time it is asked for in one search and given again after. */
    private fun tangentsMeasured(): (Double) -> Vec3 {
        val measured = LinkedHashMap<Double, Vec3>()
        return { t -> measured.getOrPut(t) { derivative(t).normalized().also { ContactWork.rates += 1 } } }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (other is ContactCurve && spine.coincidesWith(other.spine, tolerance) && surface == other.surface)

    /**
     * Spans of the parameter with a proven bound on how far the tangent turns over each. The map to the surface
     * stretches the spine by at most 1 + δ and shrinks it by at most 1 - ε, each the offset times the surface's
     * curvature on its own side ([leaning]), and adds the surface's own bending, so its curvature is at most
     * `((1 + δ)κ + k(1 + 3 max(δ, ε))) / (1 - ε)²`. A ball inside a hollow is only stretched onto it, however near it
     * comes to filling the hollow; one over a ridge is shrunk, to nothing where the ridge is as sharp as the ball.
     */
    internal fun pieces(over: Pair<Double, Double>? = null): List<Triple<Double, Double, Double>> =
        bounded.firstOrNull { it.first == over }?.second ?: over?.let(::keptOver) ?: boundedPieces(over).also { found ->
            bounded = (listOf(over to found) + bounded).take(PIECES_KEPT)
        }

    /**
     * The pieces of a kept stretch holding all of [over], cut to it: a piece's curvature bounds its every part's, so a box
     * of a part of an edge reads its edge's pieces and bounds none anew.
     */
    private fun keptOver(over: Pair<Double, Double>): List<Triple<Double, Double, Double>>? {
        val (from, to) = over
        val kept = bounded.firstOrNull { (span, _) -> span != null && span.first <= from && to <= span.second } ?: return null
        return kept.second.filter { it.second > from && it.first < to }.map { piece ->
            if (from <= piece.first && piece.second <= to) piece else cutTo(maxOf(piece.first, from), minOf(piece.second, to), piece)
        }
    }

    /**
     * The part from [low] to [high] of [piece], turning by no more than the piece's curvature takes it over its own arc:
     * given the whole piece's turn, a part a hundred times shorter would be read as bent a hundred times as sharply.
     */
    private fun cutTo(low: Double, high: Double, piece: Triple<Double, Double, Double>): Triple<Double, Double, Double> {
        val (from, to, bend) = piece
        val share = point(low).distanceTo(point(high)) / point(from).distanceTo(point(to))
        return Triple(low, high, if (share < 1.0) bend * share else bend)
    }

    // The pieces of the last few stretches asked: an edge's own stretch is asked again by every scan across its face.
    @Volatile
    private var bounded: List<Pair<Pair<Double, Double>?, List<Triple<Double, Double, Double>>>> = emptyList()

    /** The parameters the whole spine runs over. */
    private fun spineSpan(): Pair<Double, Double> = spine.period?.let { 0.0 to it } ?: openSpan()
        ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "contacts along open centre paths are not built yet")

    /** The parameters an open spine runs over, where it says; null for a closed one or one that does not. */
    internal fun openSpan(): Pair<Double, Double>? = (spine as? ConicalSpiral)?.span?.let { it.start to it.endInclusive }
        ?: (spine as? EasedSpine)?.span?.let { it.start to it.endInclusive }
        ?: (spine as? IntersectionCurve)?.let { 0.0 to it.trace.lengths.last() }
        ?: (spine as? TouchingBranch)?.let { 0.0 to it.span }
        ?: (spine as? BSplineCurve)?.knots?.takeIf { spine.period == null }?.let { it.first() to it.last() }
        ?: (spine as? ContactCurve)?.openSpan()
        ?: (spine as? Parabola)?.let { 0.0 to 1.0 }

    /** [t] held where an open spine runs, as far as it says: past its ends the spine has no points to touch from. */
    internal fun held(t: Double): Double = if (spine.period != null) t else openSpan()?.let { (low, high) -> t.coerceIn(low, high) } ?: t

    private fun boundedPieces(over: Pair<Double, Double>?): List<Triple<Double, Double, Double>> {
        val (low, high) = over ?: spineSpan()
        // A spine's corners end pieces: the contact's tangent jumps there, and is bounded on either side.
        val corners = (spine as? BSplineCurve)?.corners(low, high).orEmpty()
        return (0 until PIECES).flatMap { index ->
            val (from, to) = low + (high - low) * index / PIECES to low + (high - low) * (index + 1) / PIECES
            val cuts = listOf(from) + corners.filter { it > from && it < to } + to
            cuts.zipWithNext().flatMap { (a, b) -> bounded(a, b) }
        }
    }

    /**
     * The piece from [from] to [to] with its bend's bound, halved where none holds until each half has one or is no
     * longer than the tolerance: a bound read off a spine's control points loosens as the stretch it covers grows.
     */
    private fun bounded(from: Double, to: Double): List<Triple<Double, Double, Double>> {
        val bend = bendOver(from, to)
        if (bend.isFinite() || point(from).distanceTo(point(to)) <= Tolerance.DEFAULT.linear) return listOf(Triple(from, to, bend))
        val middle = (from + to) / 2
        return bounded(from, middle) + bounded(middle, to)
    }

    /** A bound on how far the contact's tangent turns over the parameters from [from] to [to]: its curvature's over its arc. */
    private fun bendOver(from: Double, to: Double): Double {
        val (p, q) = point(from) to point(to)
        val bending = surface.curvatureBound((p + q) / 2.0, p.distanceTo(q))
        val ends = listOf(from, to).map(::leaning)
        val margin = if (evenlyAt(from, to)) 1.0 else marginOver(from, to)
        val (shrinkMost, stretchMost) = leaningMost(from, to, bending)
        val shrink = minOf(ends.maxOf { it.endInclusive }.coerceAtLeast(0.0) * margin, shrinkMost)
        val stretch = minOf(ends.maxOf { -it.start }.coerceAtLeast(0.0) * margin, stretchMost)
        val curvature = curvatureOver(from, to, bending, shrink, stretch)
        return if (curvature.isFinite()) curvature * p.distanceTo(q) * ARC_PER_CHORD else Double.POSITIVE_INFINITY
    }

    /** [bendOver] where it is within [PIECE_BEND], as its arc's bound from the chord needs; no bound past it. */
    private fun chordTurn(from: Double, to: Double): Double = bendOver(from, to).takeIf { it <= PIECE_BEND } ?: Double.POSITIVE_INFINITY

    /**
     * A bound on the contact's curvature over the piece from [from] to [to], from the most the map onto the surface
     * shrinks and stretches the spine's motion there: as the map's general bound gives it, or less where the ball keeps
     * one distance off a surface whose map is known exactly ([evenCurvature]).
     */
    private fun curvatureOver(from: Double, to: Double, bending: Double, shrink: Double, stretch: Double): Double {
        val spineBend = spine.curvatureOver(from, to)
        val mapped = if (shrink < 1.0) {
            ((1 + stretch) * spineBend + bending * (1 + THIRD_ORDER * maxOf(stretch, shrink))) / ((1 - shrink) * (1 - shrink))
        } else {
            Double.POSITIVE_INFINITY
        }
        return if (keepsDistance(from, to)) minOf(mapped, evenCurvature(from, to, spineBend)) else mapped
    }

    /**
     * How far above its ends' the Hessian over the piece from [from] to [to] is taken to be: the distance function's
     * second derivatives, each about one over the distance to a centre of the surface's curvature, change over a move
     * of the ball's centre by about twice the move over that distance, here doubled again; and at most the margin of a
     * 64th of a turn. A piece of a short stretch, as of an edge, so keeps its ends' own leaning. That is taken from the
     * ends' second derivatives, not proven.
     */
    private fun marginOver(from: Double, to: Double): Double {
        val sharpest = listOf(from, to).maxOf { t ->
            surface.hessian(spine.point(t)).symmetricEigenRange().let { maxOf(-it.start, it.endInclusive) }
        }
        return (1.0 + HESSIAN_CHANGE * spine.point(from).distanceTo(spine.point(to)) * sharpest).coerceAtMost(HESSIAN_MARGIN)
    }

    /**
     * The most the map onto the surface may shrink and stretch the spine's motion over the piece from [from] to [to],
     * proven from [bending], a bound on the surface's curvatures there, where the ball keeps one distance off it: a
     * curvature k at distance f gives the distance function a second derivative k / (1 + f k), so the map scales by
     * 1 / (1 + f k), which shrinks by less than f k / (1 + f k) and stretches by less than f k / (1 − f k). Without
     * bound where the distance changes along the piece, taken from its ends and middle as [evenlyAt] takes it, or where
     * a hollow is as sharp as the ball.
     */
    private fun leaningMost(from: Double, to: Double, bending: Double): Pair<Double, Double> {
        val (start, middle, end) = listOf(from, (from + to) / 2, to).map(::offset)
        val near = EVEN_OFFSET * (1.0 + abs(start))
        if (abs(middle - start) > near || abs(end - start) > near) return Double.POSITIVE_INFINITY to Double.POSITIVE_INFINITY
        val most = maxOf(abs(start), abs(middle), abs(end)) * bending
        return most / (1.0 + most) to if (most < 1.0) most / (1.0 - most) else Double.POSITIVE_INFINITY
    }

    /**
     * Whether the map onto the surface scales the spine's motion alike all over the piece from [from] to [to]: on a
     * plane, a cylinder or a sphere it scales by the distance alone, and a ball of one size keeps its centre at one
     * distance, as at the piece's ends and middle. The margin for its Hessian turning over the piece is then nothing:
     * a ball as large as a round it rolls over is shrunk onto it all along by as much as at either end. That is taken
     * from the three distances, not proven.
     */
    private fun evenlyAt(from: Double, to: Double): Boolean {
        if (surface !is Plane && surface !is Cylinder && surface !is Sphere) return false
        return keepsDistance(from, to)
    }

    /** Whether the ball's centre keeps one distance off the surface over the piece from [from] to [to], taken from its ends and middle as [evenlyAt] takes it. */
    private fun keepsDistance(from: Double, to: Double): Boolean {
        val (start, middle, end) = listOf(from, (from + to) / 2, to).map(::offset)
        val near = EVEN_OFFSET * (1.0 + abs(start))
        return abs(middle - start) <= near && abs(end - start) <= near
    }

    /**
     * A bound on the contact's curvature over the piece from [from] to [to] where the ball's centre keeps one distance
     * off a plane, a cylinder or a sphere all along it ([evenlyAt]), from [spineBend], a bound on the spine's there. The
     * contact is then the spine carried by a fixed map. Off a plane it is the spine moved along the normal: it bends as
     * much. Off a sphere it is the spine scaled about the centre, from the distance ρ of the centre to the radius R: it
     * bends ρ/R as much. Off a cylinder, unrolled with the spine's own cylinder, it is the spine with its motion round
     * the axis scaled by λ = R/ρ and along it kept. Its curvature has a part across the cylinder, the cylinder's normal
     * curvature along it, at most cos²φ/R for the angle φ the contact runs at from round the axis, and a part along it,
     * the unrolled curve's: a motion whose share along the axis is s, scaled to a speed μ = √(λ² + (1 − λ²)s²) of its
     * own, bends at most λ/μ³ as much as the spine. The spine's tangent keeps within its turn over the piece, at most
     * its curvature times its arc, of its tangent at either end, which bounds the least share along the axis.
     */
    private fun evenCurvature(from: Double, to: Double, spineBend: Double): Double = when (val surface = surface) {
        is Plane -> spineBend
        is Sphere -> {
            val apart = listOf(from, (from + to) / 2, to).maxOf { spine.point(it).distanceTo(surface.frame.origin) }
            spineBend * apart / surface.radius
        }
        is Cylinder -> {
            val axis = surface.frame.z
            val apart = listOf(from, (from + to) / 2, to).map { t ->
                (spine.point(t) - surface.frame.origin).let { (it - axis * (it dot axis)).length }
            }
            val (scaleLeast, scaleMost) = surface.radius / apart.max() to surface.radius / apart.min()
            val turn = spineBend * spine.point(from).distanceTo(spine.point(to)) * ARC_PER_CHORD
            val nearest = if (turn <= SPINE_TURN) {
                listOf(from, to).minOf { acos(abs(spine.derivative(it).normalized() dot axis).coerceAtMost(1.0)) } + turn
            } else {
                PI / 2
            }
            val along = if (nearest < PI / 2) cos(nearest) else 0.0
            if (scaleLeast < 1.0 && scaleMost > 1.0) return Double.POSITIVE_INFINITY
            if (scaleMost <= 1.0) {
                val speed = sqrt(scaleLeast * scaleLeast + (1 - scaleLeast * scaleLeast) * along * along)
                val unrolled = scaleMost * spineBend / (speed * speed * speed)
                val across = scaleMost * scaleMost * (1 - along * along) / (speed * speed * surface.radius)
                sqrt(unrolled * unrolled + across * across)
            } else {
                // Inside a bore the motion round it is stretched: no slower than the spine's, and the normal curvature at most the bore's.
                sqrt(scaleMost * spineBend * scaleMost * spineBend + 1 / (surface.radius * surface.radius))
            }
        }
        is Torus -> torusCurvature(surface, from, to, spineBend)
        else -> Double.POSITIVE_INFINITY
    }

    /**
     * Off a torus the contact's point is the nearest point q of the torus's middle circle, of radius R, moved toward the
     * spine's point s by the share λ = r/ρ of the way, from the tube's radius r and the centre's distance ρ from the
     * circle: c = q + λ(s − q). Along the spine at unit speed, bending by κ at most, with d its distance from the axis
     * and φ its angle round it: q turns as φ does, φ' at most 1/d and φ'' at most κ/d + 1/d², so q'' is at most
     * R√((κ/d + 1/d²)² + 1/d⁴) and c'' at most λκ + |1 − λ| that. The contact moves across the circle's plane through
     * the axis at λ times the spine's speed and round the axis at λ + (1 − λ)R/d times it, no slower than the less of
     * the two; its curvature is at most c'' over that squared. The spine keeps within half its arc of its ends' distances
     * from the axis; that arc is its chord lengthened by [ARC_PER_CHORD] where it turns by no more than [SPINE_TURN].
     */
    private fun torusCurvature(torus: Torus, from: Double, to: Double, spineBend: Double): Double {
        val chord = spine.point(from).distanceTo(spine.point(to))
        if (spineBend * chord * ARC_PER_CHORD > SPINE_TURN) return Double.POSITIVE_INFINITY
        val axis = torus.frame.z
        val samples = listOf(from, (from + to) / 2, to).map { t -> spine.point(t) - torus.frame.origin }
        val fromAxis = samples.map { (it - axis * (it dot axis)).length }
        val nearest = minOf(fromAxis.first(), fromAxis.last()) - chord * ARC_PER_CHORD / 2
        if (nearest <= 0.0) return Double.POSITIVE_INFINITY
        val shares = samples.zip(fromAxis).map { (p, d) -> torus.minor / hypot(d - torus.major, p dot axis) }
        val (shareLeast, shareMost) = shares.min() to shares.max()
        val circle = torus.major * hypot(spineBend / nearest + 1 / (nearest * nearest), 1 / (nearest * nearest))
        val bent = shareMost * spineBend + maxOf(abs(1 - shareLeast), abs(1 - shareMost)) * circle
        // Round the axis λ + (1 − λ)R/d: above λ where the share is less than one, falling to nothing near the axis where it is more.
        val speed = when {
            shareMost < 1.0 -> shareLeast
            shareLeast >= 1.0 -> shareLeast - (shareMost - 1) * torus.major / nearest
            else -> 0.0
        }
        return if (speed > 0.0) bent / (speed * speed) else Double.POSITIVE_INFINITY
    }

    /**
     * How the map onto the surface scales the spine's motion at [t], less one: between the least and the greatest
     * eigenvalue of the distance function's second derivatives there times the offset, with its sign. More than nothing
     * shrinks, on the side the surface bulges toward; less stretches, inside where it is hollow.
     */
    private fun leaning(t: Double) = (surface.hessian(spine.point(t)) * offset(t)).symmetricEigenRange()

    override fun toString(): String = "ContactCurve($spine on ${surface::class.simpleName})"

    private companion object {
        const val PIECES = 64
        const val PIECES_KEPT = 4

        const val PARAMETER_STEPS = 16

        /** Where the spine moves a 64th of a turn over a piece its Hessian there is taken as at most this much above its ends'. */
        const val HESSIAN_MARGIN = 1.25
        const val HESSIAN_CHANGE = 4.0

        /** Distances of a ball's centre from the surface that agree this nearly, against their size, are one. */
        const val EVEN_OFFSET = 1e-9
        const val THIRD_ORDER = 3.0

        /** A spine piece turning by no more than this is no longer than its chord lengthens by [ARC_PER_CHORD]. */
        const val SPINE_TURN = 1.0
    }
}

/** The work contacts are asked for, counted the same on every machine. */
internal object ContactWork {
    /** How many times a contact's tangent was measured in a search for its extremes. */
    var rates: Long = 0L
}

/**
 * A bound on the curve's curvature everywhere; infinite where none is known. A branch through a point where its
 * surfaces touch bends over its caps as its traced part does beside them, as [TouchingBranch.chords] counts them.
 */
internal fun Curve.curvatureBound(): Double = when (this) {
    is Line -> 0.0
    is Circle -> 1.0 / radius
    is Ellipse -> maxOf(major / (minor * minor), minor / (major * major))
    is TorusSection, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide, is SectionAcross, is BSplineCurve -> Double.POSITIVE_INFINITY
    is ConicalSpiral -> curvatureBound
    is EasedSpine -> curvatureBound
    is Parabola -> curvatureBound
    is IntersectionCurve -> 1.0 / leastRadius
    is TouchingBranch -> 1.0 / leastRadius
    is ContactCurve -> pieces().maxOf { (from, to, bend) -> bend / (point(from).distanceTo(point(to)) * ARC_PER_CHORD) }
}

/**
 * A bound on the curve's curvature over its parameters from [from] to [to]: a traced curve's is that of its pieces
 * there, a branch through a touching point's its traced pieces' there and, over a cap, the traced piece beside it;
 * any other's its bound everywhere. A trace bends most where its surfaces cross most gently, near a touching point,
 * and a bound taken from there alone would hold a contact on the rest of it to that.
 */
internal fun Curve.curvatureOver(from: Double, to: Double): Double = when (this) {
    is IntersectionCurve -> trace.curvatureOver(from, to)
    is TouchingBranch -> curvatureOver(from, to)
    is EasedSpine -> curvatureOver(from, to)
    is Parabola -> curvatureOver(from, to)
    is BSplineCurve -> curvatureOver(from, to)
    is ContactCurve -> if (from == to) {
        0.0
    } else {
        pieces(minOf(from, to) to maxOf(from, to)).maxOf { (a, b, bend) ->
            bend / (point(a).distanceTo(point(b)) * ARC_PER_CHORD)
        }
    }
    else -> curvatureBound()
}

/**
 * A bound on the curve's curvature where it passes within [within] of [p]: a traced curve's is that of its pieces
 * there, a parabola's its sharpest there, any other's its bound everywhere. A fillet round a traced edge or a parabola
 * that bends more sharply than the fillet's radius somewhere along it bends without bound only there.
 */
internal fun Curve.curvatureNear(p: Vec3, within: Double): Double {
    if (this is Parabola) return curvatureNear(p, within)
    if (this !is IntersectionCurve) return curvatureBound()
    val piece = trace.curvatureNear(p, within)
    val torus = first as? Torus ?: second as? Torus
    val sphere = first as? Sphere ?: second as? Sphere
    return if (sphere != null && torus != null) minOf(piece, torus.crossingBend(sphere)) else piece
}

// In meridian angle, the spherical section has x = rho - delta and y squared = delta (2 rho - delta).
internal fun Torus.crossingBend(sphere: Sphere): Double {
    val v = sphere.frame.origin - frame.origin
    val h = v dot frame.z
    val d = frame.offAxis(sphere.frame.origin)
    val gap = hypot(major - d, h)
    if (d <= gap) return Double.POSITIVE_INFINITY
    val mean = (sphere.radius * sphere.radius - minor * minor - gap * gap) / (2.0 * d)
    val swing = minor * gap / d
    val low = mean - swing
    val high = mean + swing
    val other = 2.0 * (major - minor) - high
    if (low <= 0.0 || other <= 0.0) return Double.POSITIVE_INFINITY
    val floor = sqrt(low * other)
    // Both derivatives of delta are bounded by its amplitude. The x,z velocity has length at least minor - swing.
    val product = swing * (major + minor) + high * minor
    val sideRate = product / floor
    val sideBend = (product + swing * (2.0 * minor + swing) + sideRate * sideRate) / floor
    val speed = minor - swing
    return hypot(minor + swing, sideBend) / (speed * speed)
}

/** A bound on the arc length from [from] to [to]: the chords between its pieces' ends, lengthened as their bends allow. */
internal fun ContactCurve.contactLength(from: Double, to: Double): Double {
    if (from == to) return 0.0
    val (low, high) = minOf(from, to) to maxOf(from, to)
    val period = period
    val span = if (period == null) low to high else null
    val ends = pieces(span).map { it.first }.flatMap { end -> period?.let { listOf(end - it, end, end + it) } ?: listOf(end) }
    val inner = ends.filter { it > low && it < high }.sorted()
    return (listOf(low) + inner + high).zipWithNext { a, b -> point(a).distanceTo(point(b)) }.sum() * ARC_PER_CHORD
}
