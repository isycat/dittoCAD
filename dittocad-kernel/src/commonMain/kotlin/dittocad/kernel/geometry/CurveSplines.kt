package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * [this] curve from [from] to [to] as a B-spline: exactly for a line, a circle, an ellipse and a B-spline, which a
 * B-spline writes as they are (a circle's and an ellipse's arcs as rational quadratics); any other within [tolerance]
 * of it, a cubic through points of it with its own direction at each, closer together where it bends.
 */
fun Curve.asSpline(from: Double, to: Double, tolerance: Double): BSplineCurve = when (this) {
    is BSplineCurve -> between(from, to)
    is Line -> BSplineCurve(1, listOf(from, from, to, to), listOf(point(from), point(to)))
    is Circle -> conicArc(frame.origin, frame.x * radius, frame.y * radius, from, to)
    is Ellipse -> conicArc(frame.origin, frame.x * major, frame.y * minor, from, to)
    else -> hermiteThrough(::point, ::derivative, from, to, tolerance)
}

/**
 * [this] curve, which lies in the plane square to [up], offset [distance] to its left in that plane, seen from [up]
 * (to its right where [distance] is negative), within [tolerance]: a cubic through points of the offset, its direction
 * there at each. Where it bends tighter than [distance] the offset folds back on itself, as an offset does.
 */
fun BSplineCurve.offsetInPlane(distance: Double, up: Vec3, tolerance: Double): BSplineCurve {
    if (distance == 0.0) return this
    val left = { t: Double -> (up cross derivative(t)).let { it * (1 / it.length) } }
    // The left's turn along the curve: the turn of up × C', less what of it runs along the left itself.
    val turning = { t: Double ->
        val across = up cross derivative(t)
        val turn = up cross secondDerivative(t)
        val unit = across * (1 / across.length)
        (turn - unit * (unit dot turn)) * (1 / across.length)
    }
    return hermiteThrough({ point(it) + left(it) * distance }, { derivative(it) + turning(it) * distance }, from, to, tolerance)
}

/**
 * [this] curve from [s] to [t], clamped at both: each knot inserted until it is written as often as the degree, by
 * Boehm's algorithm on the weighted control points (The NURBS Book, A5.1), so the piece of a rational curve is that
 * curve exactly. A parameter outside the knots is taken at the nearer end.
 */
fun BSplineCurve.between(s: Double, t: Double): BSplineCurve = splitAt(s).second.splitAt(t).first

/** [this] curve cut at [t] into the piece before it and the piece after, each clamped; at an end, the whole curve on both sides. */
fun BSplineCurve.splitAt(t: Double): Pair<BSplineCurve, BSplineCurve> {
    if (t <= from || t >= to) return this to this
    val p = degree
    val weighted = weights
    // Each control point weighed, with its weight last: what knot insertion acts on for a rational curve.
    val start = points.mapIndexed { i, q -> (weighted?.get(i) ?: 1.0).let { w -> doubleArrayOf(q.x * w, q.y * w, q.z * w, w) } }
    val (knotsAfter, homogeneous) = (knots.count { it == t } until p).fold(knots to start) { (knots, net), _ ->
        val k = knots.indexOfLast { it <= t }
        val next = (0..net.size).map { i ->
            when {
                i <= k - p -> net[i]
                i <= k -> ((t - knots[i]) / (knots[i + p] - knots[i])).let { a ->
                    DoubleArray(WEIGHED) {
                        net[i][it] * a +
                            net[i - 1][it] * (1 - a)
                    }
                }
                else -> net[i - 1]
            }
        }
        (knots.take(k + 1) + t + knots.drop(k + 1)) to next
    }
    val cut = knotsAfter.indexOfFirst { it == t }
    fun curve(knots: List<Double>, net: List<DoubleArray>) = BSplineCurve(
        p,
        knots,
        net.map { Vec3(it[0] / it[WEIGHT], it[1] / it[WEIGHT], it[2] / it[WEIGHT]) },
        net.map { it[WEIGHT] }.takeIf { weighted != null },
    )
    return curve(knotsAfter.take(cut + p) + t, homogeneous.take(cut)) to curve(listOf(t) + knotsAfter.drop(cut), homogeneous.drop(cut - 1))
}

/**
 * [this] closed curve, its end where its start is, run once round from [t] instead: the piece from [t] to its end, then
 * the piece from its start to [t], shifted on by its span so the parameters run on from [t] to [t] plus the span. The
 * same points, the same curve; the second piece's weights scaled to meet the first's at the join, as a rational
 * curve's control points are weighed up to a factor. At an end, the curve itself.
 */
fun BSplineCurve.startingAt(t: Double): BSplineCurve {
    if (t <= from || t >= to) return this
    val (before, after) = splitAt(t)
    val span = to - from
    val scale = (after.weights?.last() ?: 1.0) / (before.weights?.first() ?: 1.0)
    return BSplineCurve(
        degree,
        after.knots.dropLast(1) + before.knots.drop(degree + 1).map { it + span },
        after.points + before.points.drop(1),
        after.weights?.let { it + before.weights.orEmpty().drop(1).map { w -> w * scale } },
    )
}

/**
 * [this] curve run on to [t]: past its end where [t] is after it, back past its start where it is before, each by its
 * end span's own polynomial carried on, so the curve is unchanged where it was. The new stretch is that span's piece of
 * the curve, written as a Bézier from the span's start to [t] by de Casteljau's steps at the share [t] is of the span,
 * past 1 (The NURBS Book, A5.6), on the weighted points of a rational curve. [t] within it gives the curve itself.
 */
fun BSplineCurve.extendedTo(t: Double): BSplineCurve = when {
    t > to -> runOn(t)
    t < from -> (from + to).let { about -> reversed(about).runOn(about - t).reversed(about) }
    else -> this
}

/** [this] curve run on past its end to [t], after it. */
private fun BSplineCurve.runOn(t: Double): BSplineCurve {
    val spanStart = knots.last { it < to }
    val span = between(spanStart, to)
    val share = (t - spanStart) / (to - spanStart)
    val net = span.points.mapIndexed { i, q -> (span.weights?.get(i) ?: 1.0).let { w -> doubleArrayOf(q.x * w, q.y * w, q.z * w, w) } }
    val levels = generateSequence(net) { level ->
        level.zipWithNext { a, b -> DoubleArray(WEIGHED) { a[it] + (b[it] - a[it]) * share } }.takeIf { it.isNotEmpty() }
    }.toList()
    val tail = levels.map { it.first() }
    val tailPoints = tail.map { Vec3(it[0] / it[WEIGHT], it[1] / it[WEIGHT], it[2] / it[WEIGHT]) }
    val tailWeights = tail.map { it[WEIGHT] }
    if (spanStart <= from) {
        return BSplineCurve(degree, List(degree + 1) { from } + List(degree + 1) { t }, tailPoints, tailWeights.takeIf { weights != null })
    }
    val head = between(from, spanStart)
    return BSplineCurve(
        degree,
        head.knots.dropLast(1) + List(degree + 1) { t },
        head.points + tailPoints.drop(1),
        weights?.let { head.weights.orEmpty() + tailWeights.drop(1) },
    )
}

/** [this] curve run the other way: a parameter u of it is [about] - u of the curve. */
private fun BSplineCurve.reversed(about: Double): BSplineCurve =
    BSplineCurve(degree, knots.reversed().map { about - it }, points.reversed(), weights?.reversed())

/**
 * The arc of the ellipse about [centre] with half axes [x] and [y], from angle [from] to [to] anticlockwise, as a
 * rational quadratic: a piece for each quarter turn or less, its middle control point where the tangents at its ends
 * meet, weighed by the cosine of half its turn (The NURBS Book, A7.1).
 */
fun conicArc(centre: Vec3, x: Vec3, y: Vec3, from: Double, to: Double): BSplineCurve {
    val pieces = max(1, ceil((to - from) / (PI / 2) - SAME_TURN).toInt())
    val turn = (to - from) / pieces
    val at = { angle: Double, stretch: Double -> centre + (x * cos(angle) + y * sin(angle)) * stretch }
    val middle = cos(turn / 2)
    val points = listOf(at(from, 1.0)) + (0 until pieces).flatMap { i ->
        val a = from + turn * i
        listOf(at(a + turn / 2, 1 / middle), at(a + turn, 1.0))
    }
    val weights = listOf(1.0) + (0 until pieces).flatMap { listOf(middle, 1.0) }
    val joints = (1 until pieces).flatMap { i -> (from + turn * i).let { listOf(it, it) } }
    return BSplineCurve(2, listOf(from, from, from) + joints + listOf(to, to, to), points, weights)
}

/** [this] curve from [from] to [to] as a cubic B-spline through points of it within [tolerance], over its own parameters. */
internal fun Curve.asCubic(from: Double, to: Double, tolerance: Double): BSplineCurve =
    hermiteThrough(::point, ::derivative, from, to, tolerance)

/**
 * The curve at [point], its direction [derivative], from [from] to [to] as a cubic B-spline through points of it, its
 * direction there at each: a span halved until it lies within [tolerance] of the curve at its middle and quarters, or
 * it is [SMALLEST_SPAN] of the whole long.
 */
internal fun hermiteThrough(
    point: (Double) -> Vec3,
    derivative: (Double) -> Vec3,
    from: Double,
    to: Double,
    tolerance: Double,
): BSplineCurve = hermitesThrough(listOf(point to derivative), from, to, tolerance).single()

/**
 * Each of [curves], a point and a direction at each parameter, from [from] to [to] as a cubic B-spline through points
 * of it, its direction there at each, all cut at the same places: a span halved until each lies within [tolerance] of
 * its curve at the span's middle and quarters, or it is [SMALLEST_SPAN] of the whole long.
 */
private fun hermitesThrough(
    curves: List<Pair<(Double) -> Vec3, (Double) -> Vec3>>,
    from: Double,
    to: Double,
    tolerance: Double,
    breaks: List<Double> = emptyList(),
): List<BSplineCurve> {
    val range = to - from
    fun piece(curve: Pair<(Double) -> Vec3, (Double) -> Vec3>, a: Double, b: Double): List<Vec3> {
        val (point, derivative) = curve
        val third = (b - a) / 3
        return listOf(point(a) + derivative(a) * third, point(b) - derivative(b) * third, point(b))
    }

    // A cubic's point a share [s] along, by its Bernstein weights: its degree is its inner points' binomial.
    fun along(curve: Pair<(Double) -> Vec3, (Double) -> Vec3>, a: Double, b: Double, s: Double): Vec3 =
        piece(curve, a, b).let { (c1, c2, end) ->
            val r = 1 - s
            curve.first(a) * (r * r * r) + c1 * (CUBIC * r * r * s) + c2 * (CUBIC * r * s * s) + end * (s * s * s)
        }

    // Checked at its quarters too: a curve that eases symmetrically, as a smootherstep does, meets the cubic at its middle.
    fun strays(a: Double, b: Double): Boolean = curves.any { curve ->
        CHECKED.any { s -> along(curve, a, b, s).distanceTo(curve.first(a + (b - a) * s)) > tolerance }
    }
    val cuts = (listOf(from, to) + breaks.filter { it > from && it < to }).sorted().distinct().toMutableList()
    var i = 0
    while (i < cuts.size - 1) {
        val (a, b) = cuts[i] to cuts[i + 1]
        if (b - a > range * SMALLEST_SPAN && strays(a, b)) cuts.add(i + 1, (a + b) / 2) else i++
    }
    val knots = listOf(from) + cuts.flatMap { listOf(it, it, it) } + to
    return curves.map { curve ->
        BSplineCurve(CUBIC, knots, listOf(curve.first(from)) + cuts.zipWithNext { a, b -> piece(curve, a, b) }.flatten())
    }
}

/**
 * [this] ruled surface from [from] to [to] along its curves, and [across] its rulings, as a B-spline over the same
 * parameters, cubic along the curves and straight across: both curves fitted within [tolerance], cut at the same places,
 * [breaks] among them, where the fit takes the curves' points and directions as they are, and joined point to point,
 * each ruling carried on straight to the ends of [across].
 */
internal fun Ruled.asSpline(
    from: Double,
    to: Double,
    tolerance: Double,
    breaks: List<Double> = emptyList(),
    across: ClosedFloatingPointRange<Double> = 0.0..1.0,
): BSplineSurface {
    val rails = listOf(first::point to first::derivative, second::point to second::derivative)
    val (one, other) = hermitesThrough(rails, from, to, tolerance, breaks)
    val (low, high) = across.start to across.endInclusive
    val net = one.points.zip(other.points) { a, b -> listOf(a + (b - a) * low, a + (b - a) * high) }
    return BSplineSurface(CUBIC, 1, one.knots, listOf(low, low, high, high), net)
}

// The weighed coordinates of a control point, and where its weight is among them.
private const val WEIGHED = 4
private const val WEIGHT = 3
private const val CUBIC = 3

// Where along each piece a fitted cubic is held to the curve.
private val CHECKED = listOf(0.25, 0.5, 0.75)

// A turn this little past a quarter, as a share of one, is a quarter: rounding does not add a piece.
private const val SAME_TURN = 1e-9

// The shortest span a fitted spline is cut to, as a share of the whole.
private const val SMALLEST_SPAN = 1.0 / 4096
