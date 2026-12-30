package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A point where [first] and [second] touch rather than cross: their shared normal there, and the directions in the
 * shared tangent plane along which the curve they share leaves it. Near the point each surface is a height over the
 * tangent plane, found by Newton's method along the normal; the curve is where the two heights agree, and it leaves
 * along the null directions of the difference of their second derivatives. Where that difference is definite the
 * surfaces meet only at the point; where it is singular they osculate, and that is not built yet.
 */
internal class Touch(val first: Surface, val second: Surface, val point: Vec3) {
    val normal: Vec3 = first.gradient(point)
    private val across = normal.anyPerpendicular()
    private val along = normal cross across

    /** The height of [surface] above the tangent plane at the plane point [at]. */
    fun height(surface: Surface, at: Vec2): Double {
        // Worked as numbers, each step's point the one vector made: a search near a touch asks this at every point.
        val x = point.x + across.x * at.x + along.x * at.y
        val y = point.y + across.y * at.x + along.y * at.y
        val z = point.z + across.z * at.x + along.z * at.y
        val axes = 3
        val gradient = DoubleArray(axes)
        var h = 0.0
        repeat(HEIGHT_STEPS) {
            val p = Vec3(x + normal.x * h, y + normal.y * h, z + normal.z * h)
            surface.gradientInto(p, gradient, 0)
            h -= surface.signedDistance(p) / (gradient[0] * normal.x + gradient[1] * normal.y + gradient[2] * normal.z)
        }
        return h
    }

    /** The slope of [surface]'s height at [at]: its rates along the plane's two axes. */
    fun slope(surface: Surface, at: Vec2): Vec2 {
        val p = point + across * at.x + along * at.y + normal * height(surface, at)
        val gradient = surface.gradient(p)
        val rise = gradient dot normal
        return Vec2(-(gradient dot across) / rise, -(gradient dot along) / rise)
    }

    /** A direction of the tangent plane as plane coordinates, and back. */
    fun plane(direction: Vec3) = Vec2(direction dot across, direction dot along)

    fun space(at: Vec2): Vec3 = across * at.x + along * at.y

    /** The point of [first] over the plane point [at]. */
    fun lift(at: Vec2): Vec3 = point + space(at) + normal * height(first, at)

    /**
     * [surface]'s second derivatives as a height over the tangent plane: its bends along each axis and its twist. On a
     * B-spline, those of the piece before each knot line through the point where [side] says so, else of the piece after.
     */
    private fun bends(surface: Surface, side: Side = Side.AFTER): Triple<Double, Double, Double> {
        val spline = surface as? BSplineSurface
        val at = side.at
        val h = if (spline != null && at != null) spline.distanceHessian(point, side.beforeU, side.beforeV, at) else surface.hessian(point)
        val rise = surface.gradient(point) dot normal
        return Triple(-h.form(across) / rise, -(across dot (h * along)) / rise, -h.form(along) / rise)
    }

    /** Which piece of a B-spline a bend is read on, at a knot line through the point along u and along v. */
    private data class Side(val beforeU: Boolean, val beforeV: Boolean, val at: Vec2? = null) {
        companion object {
            val AFTER = Side(beforeU = false, beforeV = false)
        }
    }

    /**
     * The pieces of [surface] that meet at the point, where it is a B-spline whose knot lines pass through it, each
     * with whether a way out of the point heads into it: a knot line where the pieces join smoothly but bend apart, as
     * where a file's surface is run on straight past its border, holds the touch of each piece on its own side.
     */
    private fun sidesOf(surface: Surface): List<Pair<Side, (Vec3) -> Boolean>> {
        val spline = surface as? BSplineSurface ?: return listOf(Side.AFTER to { _: Vec3 -> true })
        val found = spline.parameters(point)
        // A knot line the point lies on, as nearly as the tolerance tells, is where it is read: each piece's bend there.
        val knotU = firstKnotAt(spline.knotsU, spline.spanU) { k ->
            spline.point(Vec2(k, found.y)).distanceTo(point) <= Tolerance.DEFAULT.linear
        }
        val knotV = firstKnotAt(spline.knotsV, spline.spanV) { k ->
            spline.point(Vec2(found.x, k)).distanceTo(point) <= Tolerance.DEFAULT.linear
        }
        val (onU, onV) = (knotU != null) to (knotV != null)
        val uv = Vec2(knotU ?: found.x, knotV ?: found.y)
        val at = spline.curved(uv)
        val metric = listOf(at.du dot at.du, at.du dot at.dv, at.dv dot at.dv)
        val under = metric[0] * metric[2] - metric[1] * metric[1]
        // The way out as parts of du and dv, by least squares on the surface's two derivatives.
        val parts = { d: Vec3 ->
            val (x, y) = (d dot at.du) to (d dot at.dv)
            Vec2((metric[2] * x - metric[1] * y) / under, (metric[0] * y - metric[1] * x) / under)
        }
        return listOf(false, true).filter { onU || !it }.flatMap { beforeU ->
            listOf(false, true).filter { onV || !it }.map { beforeV ->
                Side(beforeU, beforeV, uv) to { d: Vec3 ->
                    val w = parts(d)
                    (!onU || (w.x < 0.0) == beforeU) && (!onV || (w.y < 0.0) == beforeV)
                }
            }
        }
    }

    /**
     * How far from the point both surfaces stay heights over the tangent plane bending much as they bend at it: a share
     * of the radius the more sharply bent of them turns on. A branch's cap is exact that far out, however near the point
     * the surfaces it is traced between end.
     */
    val reach: Double = listOf(first, second).maxOf { surface ->
        val (a, b, c) = bends(surface)
        abs((a + c) / 2) + sqrt(((a - c) / 2) * ((a - c) / 2) + b * b)
    }.let { sharpest -> if (sharpest == 0.0) Double.POSITIVE_INFINITY else CHART / sharpest }

    /** The unit directions, all four ways along the two null directions, in which the curve leaves the point. */
    val directions: List<Vec3> = run {
        val (sidesA, sidesB) = parted(first) to parted(second)
        if (sidesA.size == 1 && sidesB.size == 1) {
            waysOut(bends(first), bends(second))
        } else {
            sidesA.flatMap { (sideA, headsA) ->
                sidesB.flatMap { (sideB, headsB) -> waysOut(bends(first, sideA), bends(second, sideB)).filter { headsA(it) && headsB(it) } }
            }
        }
    }

    /**
     * [sidesOf] where the pieces meeting at the point bend apart, else the one side: pieces a knot line joins with the
     * same bend, as nearly as rounding tells, hold one touch, read on either.
     */
    private fun parted(surface: Surface): List<Pair<Side, (Vec3) -> Boolean>> {
        val sides = sidesOf(surface)
        val read = sides.map { bends(surface, it.first) }
        val scale = read.maxOf { maxOf(abs(it.first), abs(it.second), abs(it.third)) }
        val apart = read.any { b ->
            val differences = listOf(b.first - read[0].first, b.second - read[0].second, b.third - read[0].third)
            differences.any { abs(it) > Tolerance.DEFAULT.angular * scale }
        }
        return if (apart) sides else listOf(Side.AFTER to { _: Vec3 -> true })
    }

    /** The four ways along the two null directions of the difference of [first] and [second]'s bends, none where it is definite. */
    private fun waysOut(first: Triple<Double, Double, Double>, second: Triple<Double, Double, Double>): List<Vec3> {
        val (a1, b1, c1) = first
        val (a2, b2, c2) = second
        val (a, b, c) = Triple(a1 - a2, b1 - b2, c1 - c2)
        val spread = sqrt(((a - c) / 2) * ((a - c) / 2) + b * b)
        val (high, low) = (a + c) / 2 + spread to (a + c) / 2 - spread
        if (minOf(abs(high), abs(low)) <= OSCULATING * maxOf(abs(high), abs(low))) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "curves where two surfaces osculate rather than cross are not built yet", listOf(point))
        }
        if (high * low > 0.0) return emptyList()
        val turn = atan2(2 * b, a - c) / 2
        val lean = atan(sqrt(-high / low))
        return listOf(turn + lean, turn - lean, turn + lean + PI, turn - lean + PI).map { space(Vec2(cos(it), sin(it))) }
    }

    private inline fun firstKnotAt(knots: List<Double>, span: ClosedFloatingPointRange<Double>, hit: (Double) -> Boolean): Double? {
        var prev = Double.NaN
        for (i in knots.indices) {
            val k = knots[i]
            if (k >= span.endInclusive) return null
            if (k > span.start && k != prev) {
                prev = k
                if (hit(k)) return k
            }
        }
        return null
    }

    fun transformed(transform: Transform) = Touch(first.transformed(transform), second.transformed(transform), transform.point(point))

    private companion object {
        const val HEIGHT_STEPS = 6
        const val OSCULATING = 1e-9

        /** The share of the radius of the more sharply bent surface the heights over the tangent plane are taken out to. */
        const val CHART = 0.5
    }
}

/**
 * The start of a branch leaving a [touch] in [direction], out to distance [length] along it. At distance s the branch
 * lies s·m(s) across the direction, with m solving (h₁ − h₂)/s² = 0: the heights' difference over s² stays regular as s
 * shrinks to nothing, so this part of the branch is found exactly where projection onto both surfaces cannot be.
 *
 * Surfaces that touch within the tolerance stand [apart] at the point by what rounding left between them, and there
 * h₁ − h₂ is that and not nothing: no curve of both passes through the point, only close by it on one side or the
 * other. The branch is the curve of the first surface and the second moved along the normal to meet it, by all of
 * [apart] at the point and by less and less of it further out, nothing at the cap's end: it lies on the first surface,
 * never further from the second than they stand apart, and it ends on the curve of both, where the traced part goes on.
 */
internal class Cap private constructor(val touch: Touch, private val ahead: Vec2, val length: Double) {
    constructor(touch: Touch, direction: Vec3, length: Double) :
        this(touch, touch.plane(direction).let { it * (1.0 / it.length) }, length)

    internal fun onto(other: Touch) = Cap(other, ahead, length)

    /** The direction the branch leaves the touching point in. */
    val direction: Vec3 get() = touch.space(ahead)
    private val aside = Vec2(-ahead.y, ahead.x)

    /** How far the first surface stands above the second at the touching point. */
    private val apart = touch.height(touch.first, Vec2(0.0, 0.0)) - touch.height(touch.second, Vec2(0.0, 0.0))

    /** The share of [apart] the second surface is moved by at distance [s]: the whole at the point, none at the end, as 1 − (s/length)³. */
    private fun moved(s: Double): Double = (s / length).let { 1.0 - it * it * it }

    /** The rate of [moved] times [apart]. */
    private fun movedRate(s: Double): Double = -CUBE * apart * s * s / (length * length * length)

    private fun gap(at: Vec2, s: Double) = touch.height(touch.first, at) - touch.height(touch.second, at) - apart * moved(s)

    // Leans and velocities found, by distance: points, velocities and every axis's extremes are asked again at the same ones.
    private val leans = arrayOfNulls<Pair<Double, Double>>(1 shl LEAN_SLOT_BITS)

    private fun slotOf(s: Double): Int = slotFor(s.hashCode(), LEAN_SLOT_BITS)

    private fun lean(s: Double): Double {
        if (s < length * SMALL) return 0.0
        val slot = slotOf(s)
        leans[slot]?.takeIf { it.first == s }?.let { return it.second }
        TracingWork.capPoints += 1
        var m = 0.0
        repeat(LEAN_STEPS) {
            val at = (ahead + aside * m) * s
            val rate = (touch.slope(touch.first, at) - touch.slope(touch.second, at)) dot aside
            m -= gap(at, s) / (s * rate)
        }
        leans[slot] = s to m
        return m
    }

    private fun planePoint(s: Double): Vec2 = (ahead + aside * lean(s)) * s

    fun point(s: Double): Vec3 = touch.lift(planePoint(s))

    private val velocities = arrayOfNulls<Pair<Double, Vec3>>(1 shl LEAN_SLOT_BITS)

    /** The branch's velocity: the plane point's, the lean's rate from the heights' slopes, lifted onto the first surface. */
    fun derivative(s: Double): Vec3 {
        val slot = slotOf(s)
        velocities[slot]?.takeIf { it.first == s }?.let { return it.second }
        return velocity(s).also { velocities[slot] = s to it }
    }

    private fun velocity(s: Double): Vec3 {
        val m = lean(s)
        val at = (ahead + aside * m) * s
        val difference = touch.slope(touch.first, at) - touch.slope(touch.second, at)
        val leanRate = if (s <
            length * SMALL
        ) {
            0.0
        } else {
            -((difference dot ahead) + m * (difference dot aside) - movedRate(s)) / (s * (difference dot aside))
        }
        val plane = ahead + aside * (m + s * leanRate)
        return touch.space(plane) + touch.normal * (touch.slope(touch.first, at) dot plane)
    }

    /**
     * The branch's curvature vector at [s]: from its velocity's change over a step a ten-thousandth of the cap, kept
     * within the cap. The branch is smooth through the touching point, where the surfaces' crossing gives no bend.
     */
    fun bend(s: Double): Vec3 {
        val step = length * BEND_STEP
        val (low, high) = (s - step).coerceIn(0.0, length - 2 * step) to (s + step).coerceIn(2 * step, length)
        return bending(derivative(s), (derivative(high) - derivative(low)) / (high - low))
    }

    fun parameter(p: Vec3): Double {
        var s = (touch.plane(p - touch.point) dot ahead).coerceIn(0.0, length)
        repeat(NEAREST_STEPS) {
            val velocity = derivative(s)
            s = (s - ((point(s) - p) dot velocity) / (velocity dot velocity)).coerceIn(0.0, length)
        }
        return s
    }

    private val spread by lazy { (0..SPREAD).map { length * it / SPREAD } }

    // Twice as far as the furthest of a spread of its points lies from the touching point: the cap runs out from there.
    private val reach by lazy { spread.maxOf { point(it).distanceTo(touch.point) } * FAR }

    // Twice the most the cap goes aside for what it goes ahead, between a spread of its points.
    private val steepest by lazy {
        spread.map { planePoint(it) dot aside }.zipWithNext().maxOf { (from, to) -> abs(to - from) } * SPREAD / length * FAR
    }

    /**
     * Whether the cap passes within [radius] of [p]: not where [p] lies further from the touching point than the cap
     * reaches, and at once where the cap's point as far ahead as [p] is that near. In the touching plane the cap is
     * a graph over the distance ahead no steeper than [steepest], so a point further aside of it than [radius] at that
     * steepness lies further than [radius] from all of it; the nearest point is sought only between the two.
     */
    fun passesWithin(p: Vec3, radius: Double): Boolean {
        val flat = touch.plane(p - touch.point)
        val ahead = flat dot ahead
        if (p.distanceTo(touch.point) > reach + radius) return false
        val beside = planePoint(ahead.coerceIn(0.0, length))
        val near = touch.lift(beside).distanceTo(p) <= radius
        val clear = ahead in 0.0..length && abs((flat - beside) dot aside) > radius * sqrt(1.0 + steepest * steepest)
        return near || (!clear && point(parameter(p)).distanceTo(p) <= radius)
    }

    private companion object {
        const val SMALL = 1e-6
        const val CUBE = 3.0
        const val SPREAD = 8
        const val FAR = 2.0
        const val LEAN_STEPS = 6
        const val LEAN_SLOT_BITS = 7
        const val NEAREST_STEPS = 8
        const val BEND_STEP = 1e-4
    }
}

/**
 * A branch of the curve where [first] and [second] meet that leaves a point where they touch: a [start] cap near it,
 * then the ordinary traced branch [tail], and an [end] cap where the tail comes back to a touching point, run
 * backwards. The parameter runs through the three in turn.
 */
class TouchingBranch internal constructor(
    val first: Surface,
    val second: Surface,
    internal val start: Cap,
    internal val tail: IntersectionCurve,
    internal val end: Cap?,
) : Curve {
    private val tailLength = tail.trace.lengths.last()
    private val total = start.length + tailLength + (end?.length ?: 0.0)

    override val period: Double? get() = null

    /** A radius no larger than the traced part's least radius of curvature, for dividing it into chords. */
    val leastRadius: Double get() = tail.leastRadius

    /** The span the parameter runs over. */
    val span: Double get() = total

    /**
     * How many chords divide the branch from [from] to [to]: the traced part piece by piece as [IntersectionCurve.chords]
     * counts it, each cap as the traced piece beside it bends.
     */
    internal fun chords(from: Double, to: Double, perPiece: (Double, Double) -> Double): Double {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val covered = { a: Double, b: Double -> (minOf(high, b) - maxOf(low, a)).coerceAtLeast(0.0) }
        val pieces = tail.trace.pieces
        val head = covered(0.0, start.length).let {
            if (it <=
                0.0
            ) {
                0.0
            } else {
                perPiece(start.length, pieces.first().curvature) * it / start.length
            }
        }
        val middle = tail.chords((low - start.length).coerceIn(0.0, tailLength), (high - start.length).coerceIn(0.0, tailLength), perPiece)
        val tip = end?.let { cap ->
            covered(start.length + tailLength, total).let {
                if (it <=
                    0.0
                ) {
                    0.0
                } else {
                    perPiece(cap.length, pieces.last().curvature) * it / cap.length
                }
            }
        } ?: 0.0
        return head + middle + tip
    }

    /** A bound on its bend over the parameters from [from] to [to]: its traced pieces' there, each cap's the traced piece's beside it, as [chords] counts them. */
    internal fun curvatureOver(from: Double, to: Double): Double {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val pieces = tail.trace.pieces
        val head = if (low <= start.length) pieces.first().curvature else 0.0
        val tip = if (end != null && high >= start.length + tailLength) pieces.last().curvature else 0.0
        val (inLow, inHigh) = (low - start.length).coerceIn(0.0, tailLength) to (high - start.length).coerceIn(0.0, tailLength)
        val middle = if (high >= start.length && low <= start.length + tailLength) tail.trace.curvatureOver(inLow, inHigh) else 0.0
        return maxOf(head, middle, tip)
    }

    /** Where the parts join, for integrating piece by piece. */
    val joins: List<Double> get() = listOf(start.length) + tail.knots.drop(1).map { start.length + it } +
        listOfNotNull(end?.let { start.length + tailLength })

    override fun point(t: Double): Vec3 = when {
        t <= start.length -> start.point(maxOf(t, 0.0))
        end != null && t >= start.length + tailLength -> end.point(minOf(total - t, end.length))
        else -> tail.point(t - start.length)
    }

    /** The curvature vector at [t]: over the traced part as its surfaces bend it, over a cap as the cap bends. */
    internal fun bend(t: Double): Vec3 = when {
        t <= start.length -> start.bend(maxOf(t, 0.0))
        end != null && t >= start.length + tailLength -> end.bend(minOf(total - t, end.length))
        else -> bendingBetween(first, second, point(t), derivative(t).normalized())
    }

    override fun derivative(t: Double): Vec3 = when {
        t <= start.length -> start.derivative(maxOf(t, 0.0))
        end != null && t >= start.length + tailLength -> -end.derivative(minOf(total - t, end.length))
        else -> tail.derivative(t - start.length)
    }

    override fun parameter(p: Vec3): Double {
        val candidates = listOfNotNull(
            start.parameter(p),
            start.length + tail.parameter(p),
            end?.let { total - it.parameter(p) },
        )
        return candidates.minBy { point(it).distanceTo(p) }
    }

    /**
     * Whether the branch passes within [radius] of [p]. Its traced part is asked first, and a cap only for a point it
     * reaches: each seed of a pipe's crossing asked every cap for its nearest point, steps of steps on the pipe's spine.
     */
    internal fun passesWithin(p: Vec3, radius: Double): Boolean =
        tailWithin(p, radius) || start.passesWithin(p, radius) || end?.passesWithin(p, radius) == true

    // The traced part lies within its error bound of its chords: its nearest point is sought only where they leave it open.
    private fun tailWithin(p: Vec3, radius: Double): Boolean {
        val off = tail.trace.chordsDistance(p)
        return when {
            off + tail.errorBound <= radius -> true
            off - tail.errorBound > radius -> false
            else -> tail.point(tail.parameter(p)).distanceTo(p) <= radius
        }
    }

    /**
     * Whether the branch runs through the ball of [radius] about [centre], in and out again, as a plain branch is asked
     * to ([Branches.runsThrough]): its traced part passes within the ball and neither of its ends lies in it. Only the
     * traced part's chords are read, never a nearest point on it; a branch whose caps alone pass the ball is not said to.
     */
    internal fun runsThrough(centre: Vec3, radius: Double): Boolean {
        val slack = tail.errorBound
        val ends = listOf(start.touch.point, end?.touch?.point ?: tail.trace.points.last())
        return ends.all { it.distanceTo(centre) > radius + slack } && tail.trace.passes(centre, radius - slack)
    }

    /**
     * Whether [p] lies nearer a touching point the branch leaves or comes into than its cap there reaches: there the
     * surfaces meet only along the null directions, so every point of their curve so near is on one of its caps.
     */
    internal fun nearTouch(p: Vec3): Boolean = nearTouch(p, 0.0)

    /** Whether all the ball of [radius] about [p] lies nearer a touching point the branch leaves or comes into than its cap reaches. */
    internal fun nearTouch(p: Vec3, radius: Double): Boolean =
        listOfNotNull(start, end).any { p.distanceTo(it.touch.point) + radius <= it.length }

    /** Grown by [by]: the surfaces, the caps' touching points and lengths and the traced part, all by length. */
    internal fun grown(by: Similarity): TouchingBranch? {
        val grownFirst = by.surface(first) ?: return null
        val grownSecond = by.surface(second) ?: return null
        val cap = { cap: Cap -> Cap(Touch(grownFirst, grownSecond, by.point(cap.touch.point)), cap.direction, by.length(cap.length)) }
        return TouchingBranch(grownFirst, grownSecond, cap(start), by.intersection(tail) ?: return null, end?.let(cap))
    }

    override fun transformed(transform: Transform) = TouchingBranch(
        first.transformed(transform),
        second.transformed(transform),
        Cap(start.touch.transformed(transform), transform.direction(start.direction), start.length),
        tail.transformed(transform),
        end?.let { Cap(it.touch.transformed(transform), transform.direction(it.direction), it.length) },
    )

    // Extremes found, by axis: a face is scanned along the same few axes again and again, and a cap's are a search along it.
    private val extremesFound = arrayOfNulls<Pair<Vec3, List<Double>>>(1 shl AXIS_SLOT_BITS)

    /** Where the tangent's share along [axis] changes sign: on the tail as a traced curve's, on the caps between evenly spread parameters. */
    override fun extremes(axis: Vec3): List<Double> {
        val slot = slotFor(axis.hashCode(), AXIS_SLOT_BITS)
        extremesFound[slot]?.takeIf { it.first == axis }?.let { return it.second }
        return extremesAlong(axis).also { extremesFound[slot] = axis to it }
    }

    private fun extremesAlong(axis: Vec3): List<Double> = capExtremes(axis, 0.0, total) + tail.extremes(axis).map { start.length + it }

    /**
     * Only the stretch from [from] to [to] is asked: of the caps, the spans between their evenly spread parameters that
     * reach into it, and of the tail its own stretch. A face is scanned along a plane of its own at each point it is asked
     * of, as a torus is at each angle round, and the extremes of a rim's edge along each scan's axis over the whole branch,
     * of which the edge is a short stretch, were most of a check of the rim's blend.
     */
    override fun extremes(axis: Vec3, from: Double, to: Double): List<Double> {
        if (from <= 0.0 && to >= total) return super.extremes(axis, from, to)
        val inTail = (from - start.length).coerceIn(0.0, tailLength) to (to - start.length).coerceIn(0.0, tailLength)
        val tailOnes = if (inTail.first <
            inTail.second
        ) {
            tail.extremes(axis, inTail.first, inTail.second).map { start.length + it }
        } else {
            emptyList()
        }
        return (capExtremes(axis, from, to) + tailOnes).filter { it > from && it < to }.sorted()
    }

    /** As [IntersectionCurve.stopsAcross] says, from [from] to [to]: the caps' extremes along [normal] there and the tail's stops. */
    internal fun stopsAcross(normal: Vec3, offset: (Vec3) -> Double, from: Double, to: Double): List<Double> {
        val inTail = (from - start.length).coerceIn(0.0, tailLength) to (to - start.length).coerceIn(0.0, tailLength)
        val tailOnes = tail.stopsAcross(normal, offset, inTail.first, inTail.second).map { start.length + it }
        // The tail's ends split it from the caps, whose extremes stand for their own stretches.
        val joins = listOfNotNull(start.length, end?.let { start.length + tailLength })
        return (capExtremes(normal, from, to) + joins + tailOnes).filter { it > from && it < to }.distinct().sorted()
    }

    /** Where the tangent's share along [axis] changes sign on the caps, between their evenly spread parameters, those reaching from [from] to [to]. */
    private fun capExtremes(axis: Vec3, from: Double, to: Double): List<Double> {
        val rate = OfNumber { t -> derivative(t).normalized() dot axis }
        return listOfNotNull(0.0 to start.length, end?.let { start.length + tailLength to total }).flatMap { (low, high) ->
            val knots = List(CAP_SAMPLES + 1) { low + (high - low) * it / CAP_SAMPLES }
            knots.zipWithNext().filter { (a, b) -> b >= from && a <= to && (rate(a) <= 0.0) != (rate(b) <= 0.0) }
                .map { (a, b) -> monotoneRoot(rate, a, b) }
        }
    }

    /**
     * Whether [other] runs where this does: the branch where two surfaces meet, each the same as one of this one's, as
     * the two halves of a full round each meet a wall along the one branch (each point of either on the other).
     */
    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is TouchingBranch &&
                samples().all { other.distanceTo(it) <= tolerance.linear } &&
                other.samples().all { distanceTo(it) <= tolerance.linear }
            )

    private fun samples(): List<Vec3> = (0..SAMPLES).map { point(total * it / SAMPLES) }

    private fun distanceTo(p: Vec3): Double = point(parameter(p)).distanceTo(p)

    override fun toString(): String = "TouchingBranch(${first::class.simpleName}, ${second::class.simpleName})"

    private companion object {
        const val CAP_SAMPLES = 16
        const val AXIS_SLOT_BITS = 4

        /** How many chords the points [coincidesWith] compares divide the branch into. */
        const val SAMPLES = 16
    }
}

/** How far a cap reaches: until the surfaces cross at this sine, where projection takes over. */
private const val HANDOVER = 0.05

/** The first cap length tried, against the region's size, doubled until the surfaces cross at [HANDOVER]. */
private const val FIRST_CAP = 1e-6

/**
 * A cap reaching further than this share of the region, and further than the touch's own [Touch.reach], means the
 * surfaces stay nearly tangent: they osculate. A region drawn about a short seam, as two small fillets' mitre down to a
 * crease, is no measure of that alone: the fillets cross at a steady angle, and their cap needs a share of their radius.
 */
private const val LONGEST_CAP = 0.125

/**
 * The cap leaving [touch] in [direction], out to where the surfaces cross at [HANDOVER]. Surfaces that cross only gently
 * there, as two blends of one radius on one face whose edges meet at a shallow angle, may not come to cross that steeply
 * as far out as the cap is exact. Two tubes whose spines cross at a shallow angle hand over where either crosses the
 * level they meet on that steeply ([Meeting.levelSine]), which the walk's steps are proven by; any other pair's cap goes
 * out as far as it is exact, and the walk takes over there wherever they cross clear of touching ([LEAST_HANDOVER]).
 * Only where they do not even that is it osculating.
 */
internal fun capOf(meeting: Meeting, touch: Touch, direction: Vec3, region: Aabb): Cap {
    val size = region.size.length
    val start = size * FIRST_CAP
    if (start == 0.0 || !start.isFinite()) {
        fail(FailureKind.INVALID_INPUT, "the curve has no finite span from its touching point", listOf(touch.point))
    }
    val longest = maxOf(size * LONGEST_CAP, minOf(size, touch.reach))
    val caps = generateSequence(start) { it * 2 }.takeWhile { it <= longest }.map { Cap(touch, direction, it) }
    return caps.firstOrNull { meeting.crossingSine(it.point(it.length)) >= HANDOVER }
        ?: caps.firstOrNull { it.length <= touch.reach && meeting.levelSine(it.point(it.length)) >= HANDOVER }
        ?: caps.lastOrNull { it.length <= touch.reach }?.takeIf { meeting.crossingSine(it.point(it.length)) >= LEAST_HANDOVER }
        ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "curves where two surfaces osculate rather than cross are not built yet",
            listOf(touch.point),
        )
}

/** The least sine at which the walk takes over from a cap gone out as far as it is exact: well clear of the surfaces touching. */
internal const val LEAST_HANDOVER = 1e-3

/**
 * The branches through the touching points [touches]: from each way out of each point a cap, then the traced branch
 * until it leaves [region] or comes back into a touching point, where it ends in that point's cap run backwards. A way
 * out that some branch already came back in by is not traced again.
 */
internal fun touchingBranches(meeting: Meeting, touches: List<Touch>, region: Aabb): List<TouchingBranch> {
    val ways = touches.flatMap { touch -> touch.directions.map { touch to it } }
    val caps = ways.associateWith { (touch, direction) -> capOf(meeting, touch, direction, region) }
    // A point where the surfaces touch with no way out, as a round touching a flat from beside it, has no branch.
    val reach = touches.associateWith { touch ->
        val longest = caps.filterKeys { it.first === touch }.values.maxOfOrNull { it.length } ?: 0.0
        longest * REACH_IN_CAPS
    }
    val marcher = Marcher(meeting, region)
    return ways.fold(emptyList<TouchingBranch>() to emptySet<Pair<Touch, Vec3>>()) { (found, used), way ->
        if (way in used) {
            found to used
        } else {
            val start = caps.getValue(way)
            // The touching point it leaves counts only once the walk has left its reach.
            var away = false
            val (outward, outBends) = marcher.walkOut(start.point(start.length), start.derivative(start.length).normalized()) { p ->
                away = away || p.distanceTo(way.first.point) >= reach.getValue(way.first)
                touches.any { p.distanceTo(it.point) < reach.getValue(it) && (away || it !== way.first) }
            }
            // A walk that takes no step from its cap's end, as where the cap reaches the region's side, leaves no branch here.
            if (outward.size < 2) return@fold found to used + way
            // A walk that leaves the region before it leaves the reach of the point it set out from has not come back to it.
            val arrival = touches.firstOrNull { outward.last().distanceTo(it.point) < reach.getValue(it) && (away || it !== way.first) }
            // Walk on in until as near the touching point as its caps reach, so the last step to a cap is a short one.
            val (inward, inBends) = if (arrival == null) {
                emptyList<Vec3>() to emptyList()
            } else {
                val rim = caps.filterKeys { it.first === arrival }.values.minOf { it.point(it.length).distanceTo(arrival.point) }
                val heading = (outward.last() - outward[outward.size - 2]).normalized()
                val (points, bends) = marcher.walkOut(outward.last(), heading) { it.distanceTo(arrival.point) <= rim }
                points.drop(1) to bends
            }
            val walked = outward + inward
            // The cap it comes in by is the one on the side it arrives from, found from how it arrives: a walk that came
            // within reach of the point passing by it, as a branch of two crossed cylinders does through their touching
            // point, came round and in from the other side, and the cap ahead of it then was the far one (report 405).
            val back = arrival?.let { touch ->
                val heading = walked.last() - touch.point
                ways.filter { it.first === touch }.maxBy { it.second dot heading }
            }
            val end = back?.let(caps::getValue)
            val kept = if (end == null) walked else walked.dropLast(1) + end.point(end.length)
            val bends = if (end == null) {
                outBends
            } else {
                (outBends + inBends).dropLast(1) + (meeting.pieceCurvature(kept[kept.size - 2], kept.last()) ?: touching(kept.last()))
            }
            val tail = IntersectionCurve(meeting.first, meeting.second, Trace(kept, meeting.tangents(kept, false), false, bends))
            found + TouchingBranch(meeting.first, meeting.second, start, tail, end) to used + way + listOfNotNull(back)
        }
    }.first
}

private const val REACH_IN_CAPS = 1.5

/**
 * The branch leaving [touch] along the way out nearest [toward], traced until it leaves [region] or has passed [to]: past
 * its end, the seam of two fillets on a narrow corner comes to where their tubes touch again on the far side.
 */
internal fun branchToward(meeting: Meeting, touch: Touch, toward: Vec3, region: Aabb, to: Vec3? = null): TouchingBranch {
    val way = touch.directions.maxByOrNull { it dot toward }
        ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "two surfaces that touch at a point meet nowhere else near it", listOf(touch.point))
    val start = capOf(meeting, touch, way, region)
    val reach = start.length * REACH_IN_CAPS
    // The walk ends where it leaves the region or comes back round to the touching point it left.
    var away = false
    var last = start.point(start.length)
    val (points, bends) = Marcher(meeting, region).walkOut(last, start.derivative(start.length).normalized()) { p ->
        away = away || p.distanceTo(touch.point) >= reach
        val passed = to != null && passes(last, p, to)
        last = p
        passed || (away && p.distanceTo(touch.point) < reach)
    }
    // A cap that reaches out of the region leaves nothing to walk.
    if (points.size < 2) {
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "two surfaces that touch at a point meet nowhere else near it", listOf(touch.point))
    }
    val tail = IntersectionCurve(meeting.first, meeting.second, Trace(points, meeting.tangents(points, false), false, bends))
    return TouchingBranch(meeting.first, meeting.second, start, tail, null)
}

/** Whether the step from [from] to [to] passes [point]: abreast of it, no further off than the step is long. */
private fun passes(from: Vec3, to: Vec3, point: Vec3): Boolean {
    val step = to - from
    val along = (point - from) dot step
    return along >= 0.0 && along < (step dot step) && point.distanceTo(from) <= 2 * step.length
}

/** A slot of 2^[bits] for a key's [hash], from the high bits of its product with the golden ratio: round numbers' hashes share their low bits. */
internal fun slotFor(hash: Int, bits: Int): Int = (hash * GOLDEN) ushr (Int.SIZE_BITS - bits)

private const val GOLDEN = -0x61c88647

/**
 * The branch without its end cap, where that cap comes back to the very point the branch leaves and one of [ends]
 * is that point: the point lies at both ends of the branch, and an edge ending there could be given either. Null
 * where the end cap comes back elsewhere or no end lies at the point.
 */
internal fun TouchingBranch.openedAtItsTouch(ends: List<Vec3>, tolerance: Tolerance): TouchingBranch? =
    eitherWay(tolerance).first().takeIf { it !== this && ends.any { end -> end.distanceTo(start.touch.point) <= tolerance.linear } }

/** The branch as it leaves its touching point either way, where it comes back to the very point it leaves; alone where it does not. */
internal fun TouchingBranch.eitherWay(tolerance: Tolerance): List<TouchingBranch> {
    val back = end?.takeIf { it.touch.point.distanceTo(start.touch.point) <= tolerance.linear } ?: return listOf(this)
    return listOf(TouchingBranch(first, second, start, tail, null), TouchingBranch(first, second, back, tail.reversed(), null))
}

/**
 * The branch the way from its touching point that [ahead] picks, run the other way from the touching point it comes in
 * to where [ahead] says so, and cut where [cut] says along it: the traced part kept up to there, the far cap dropped.
 * Null for the other way where it comes in to no touching point.
 */
internal fun TouchingBranch.leg(ahead: (TouchingBranch) -> Boolean, cut: (TouchingBranch) -> Double): TouchingBranch? {
    val way = if (ahead(this)) this else end?.let { TouchingBranch(first, second, it, tail.reversed(), start) } ?: return null
    val t = cut(way) - way.start.length
    val within = t > 0.0 && t < way.tail.trace.lengths.last()
    return if (within) TouchingBranch(first, second, way.start, way.tail.between(0.0, t), null) else way
}
