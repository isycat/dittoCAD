package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The basis functions of [degree] over a knot vector, each knot written as often as it counts: at a parameter only
 * `degree + 1` of them are not zero, those ending at the parameter's [span].
 */
internal class Basis(val degree: Int, knots: List<Double>) {
    private val knots = knots.toDoubleArray()

    /** How many functions there are: as many as control points along this direction. */
    val count = knots.size - degree - 1

    init {
        if (degree < 1) fail(FailureKind.INVALID_INPUT, "a B-spline's degree is at least 1")
        if (count <= degree) fail(FailureKind.INVALID_INPUT, "a B-spline of degree $degree needs at least ${degree + 1} control points")
        if (knots.zipWithNext().any { (a, b) -> b < a }) fail(FailureKind.INVALID_INPUT, "a B-spline's knots never decrease")
        if (knots[count] <= knots[degree]) fail(FailureKind.INVALID_INPUT, "a B-spline's knots span no parameters")
    }

    val from = this.knots[degree]
    val to = this.knots[count]

    /** The parameters where the pieces meet, the domain's ends among them. */
    val breaks: List<Double> = knots.subList(degree, count + 1).distinct()

    /** The pieces, each as the index of the knot it starts at: control points `it - degree` to `it` draw it. */
    val pieces: List<Int> = (degree until count).filter { this.knots[it] < this.knots[it + 1] }

    /** Parameters spread through every piece, [SAMPLES_PER_PIECE] to each, from which a search starts. */
    val samples: List<Double> =
        breaks.zipWithNext { a, b -> (0 until SAMPLES_PER_PIECE).map { a + (b - a) * it / SAMPLES_PER_PIECE } }.flatten() + to

    /** The widest gap between [samples]: no search moves further in one step. */
    val reach: Double = breaks.zipWithNext { a, b -> (b - a) / SAMPLES_PER_PIECE }.max()

    /**
     * The parameters inside the domain where the pieces need only meet, a knot written as often as the degree or more:
     * the curve or surface may turn a corner there, or only change its speed.
     */
    val creases: List<Double> = breaks.drop(1).dropLast(1).filter { crease -> knots.count { it == crease } >= degree }

    /** The stretches between [creases], from the domain's start to its end: smooth within each. */
    val stretches: List<ClosedFloatingPointRange<Double>> = (listOf(from) + creases + to).zipWithNext { a, b -> a..b }

    /**
     * Each stretch's own knots, clamped at both its ends, with the index of the first control point that draws it: at a
     * crease the curve or surface passes through a control point, the last of one stretch and the first of the next.
     */
    fun slices(): List<Pair<List<Double>, Int>> = stretches.map { stretch ->
        val inner = knots.filter { it > stretch.start && it < stretch.endInclusive }
        (List(degree + 1) { stretch.start } + inner + List(degree + 1) { stretch.endInclusive }) to
            knots.indexOfLast { it == stretch.start } - degree
    }

    /** How often [t] is written among the knots. */
    fun multiplicity(t: Double): Int = knots.count { it == t }

    /**
     * How one more knot at [t] remakes the control points (Boehm), of which there is then one more: entry i is the share
     * of the old point i in the new point i, the rest of it the old point before.
     */
    fun inserting(t: Double): List<Double> {
        val piece = span(t)
        return (0..count).map { i ->
            when {
                i <= piece - degree -> 1.0
                i > piece -> 0.0
                else -> (t - knots[i]) / (knots[i + degree] - knots[i])
            }
        }
    }

    /**
     * The stretches [t] lies in or within a sample's gap of, each with the parameter in it nearest [t]: a search from a
     * sample beside a crease starts on both sides of it, since the nearest sample may lie across the crease from the
     * point sought.
     */
    fun stretchesNear(t: Double): List<Pair<Int, Double>> = stretches.indices
        .filter { t >= stretches[it].start - reach && t <= stretches[it].endInclusive + reach }
        .map { it to t.coerceIn(stretches[it].start, stretches[it].endInclusive) }

    /**
     * The piece [t] lies in, as the index of the knot it starts at; a parameter outside the domain is in the nearest.
     * A knot is in the piece it starts, or with [before] in the piece it ends: the two differ in their derivatives.
     */
    fun span(t: Double, before: Boolean = false): Int {
        if (t >= to) return (count - 1 downTo degree).first { knots[it] < knots[it + 1] }
        var low = degree
        var high = count
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (knots[middle] < t || (!before && knots[middle] == t)) low = middle else high = middle
        }
        return low
    }

    /**
     * The functions not zero in piece [span] and their derivatives at [t] up to [order]: entry d holds the d-th
     * derivatives of functions `span - degree` to `span`. Each degree's values come from the degree below
     * (Cox–de Boor), and each derivative from the derivative before it of the degree below.
     */
    fun at(t: Double, span: Int, order: Int): Array<DoubleArray> {
        val values = Array(degree + 1) { DoubleArray(it + 1) }
        values[0][0] = 1.0
        for (q in 1..degree) {
            for (j in 0..q) {
                val i = span - q + j
                val rising = if (j > 0) (t - knots[i]) / (knots[i + q] - knots[i]) * values[q - 1][j - 1] else 0.0
                val falling = if (j < q) (knots[i + q + 1] - t) / (knots[i + q + 1] - knots[i + 1]) * values[q - 1][j] else 0.0
                values[q][j] = rising + falling
            }
        }
        return Array(order + 1) { derived(it, degree, span, values) }
    }

    private fun derived(order: Int, q: Int, span: Int, values: Array<DoubleArray>): DoubleArray {
        if (order == 0) return values[q]
        if (q == 0) return DoubleArray(1)
        val lower = derived(order - 1, q - 1, span, values)
        return DoubleArray(q + 1) { j ->
            val i = span - q + j
            val rising = if (j > 0) lower[j - 1] / (knots[i + q] - knots[i]) else 0.0
            val falling = if (j < q) lower[j] / (knots[i + q + 1] - knots[i + 1]) else 0.0
            q * (rising - falling)
        }
    }

    /** The knots run the other way through the same domain. */
    fun reversedKnots(): List<Double> = knots.reversed().map { knots.first() + knots.last() - it }

    private companion object {
        const val SAMPLES_PER_PIECE = 4
    }
}

/** Whether a point at distance [gap] is nearer than one at [other] by more than rounding makes of one point found twice. */
private fun nearer(gap: Double, other: Double): Boolean = gap < other * (1.0 - SAME_POINT)

private const val SAME_POINT = 1e-9

private fun checkWeights(weights: List<Double>?, count: Int) {
    if (weights == null) return
    if (weights.size != count) fail(FailureKind.INVALID_INPUT, "a rational B-spline has one weight for each control point")
    if (weights.any { it <= 0.0 }) fail(FailureKind.INVALID_INPUT, "a rational B-spline's weights are positive")
}

/**
 * A B-spline curve of [degree] through the parameters its [knots] span, each knot written as often as it counts, drawn
 * towards its control [points]; with [weights], one for each point, it is rational (a NURBS curve) and holds conics
 * exactly. It is evaluated from its definition, never refitted. Outside its knots' span it runs on as its end pieces do.
 */
data class BSplineCurve(val degree: Int, val knots: List<Double>, val points: List<Vec3>, val weights: List<Double>? = null) : Curve {
    private val basis = Basis(degree, knots)

    init {
        if (basis.count != points.size) {
            fail(
                FailureKind.INVALID_INPUT,
                "a B-spline curve of degree $degree with ${points.size} control points has ${points.size + degree + 1} knots",
            )
        }
        checkWeights(weights, points.size)
    }

    /** The first parameter its knots span. */
    val from: Double get() = basis.from

    /** The last parameter its knots span. */
    val to: Double get() = basis.to

    override val period: Double? get() = null

    private class Jet(val point: Vec3, val first: Vec3, val second: Vec3)

    /** The point at [t] and the first two derivatives there, the rational curve's by the quotient rule. */
    private fun jet(t: Double, before: Boolean = false): Jet {
        val span = basis.span(t, before)
        val functions = basis.at(t, span, 2)
        val sums = functions.map { row ->
            row.indices.fold(Vec3.ZERO to 0.0) { (sum, weight), j ->
                val index = span - degree + j
                val w = row[j] * (weights?.get(index) ?: 1.0)
                sum + points[index] * w to weight + w
            }
        }
        val (a, w) = sums[0]
        val point = a / w
        val first = (sums[1].first - point * sums[1].second) / w
        val second = (sums[2].first - first * (2.0 * sums[1].second) - point * sums[2].second) / w
        return Jet(point, first, second)
    }

    override fun point(t: Double): Vec3 = jet(t).point

    override fun derivative(t: Double): Vec3 = jet(t).first

    internal fun secondDerivative(t: Double): Vec3 = jet(t).second

    private val seeds: List<Pair<Double, Vec3>> by lazy { basis.samples.map { it to point(it) } }

    /** [seeds] in a tree: the nearest of a thousand found in a few dozen tests. */
    private val seedTree: BoxTree by lazy { BoxTree(seeds.map { Aabb(it.second, it.second) }) }

    /** The parameter of the seed nearest [p], the first of several as near. */
    private fun nearestSeed(p: Vec3): Double = seeds[checkNotNull(seedTree.nearest(p) { seeds[it].second.distanceTo(p) })].first

    /**
     * The nearest of a spread of the curve's points, refined within its smooth stretch ([within]), and within the next
     * if a crease is near; where a search ends at a crease, the stretch beyond is searched from there. The nearest is kept.
     */
    override fun parameter(p: Vec3): Double = basis.stretchesNear(nearestSeed(p))
        .map { (stretch, start) -> settled(p, stretch, within(stretch, p, start)) }
        .minBy { point(it).distanceTo(p) }

    private tailrec fun settled(p: Vec3, stretch: Int, t: Double): Double {
        val range = basis.stretches[stretch]
        val next = when {
            t == range.start && stretch > 0 -> stretch - 1
            t == range.endInclusive && stretch < basis.stretches.lastIndex -> stretch + 1
            else -> return t
        }
        val beyond = within(next, p, t)
        return if (nearer(point(beyond).distanceTo(p), point(t).distanceTo(p))) settled(p, next, beyond) else t
    }

    /** Newton's method on the distance to [p] from [start], kept within one smooth [stretch] and read from its side at its ends. */
    private fun within(stretch: Int, p: Vec3, start: Double): Double = (0 until NEAREST_STEPS).fold(start) { t, _ ->
        val range = basis.stretches[stretch]
        val at = jet(t, before = t >= range.endInclusive)
        val miss = at.point - p
        val slope = miss dot at.first
        val bend = (at.first dot at.first) + (miss dot at.second)
        val step = if (bend > 0.0) {
            -slope / bend
        } else if (slope > 0.0) {
            -basis.reach
        } else {
            basis.reach
        }
        (t + step.coerceIn(-basis.reach, basis.reach)).coerceIn(range.start, range.endInclusive)
    }

    override fun transformed(transform: Transform) = BSplineCurve(degree, knots, points.map(transform::point), weights)

    /** Where the height along [axis] turns between two of a spread of parameters; a piece of degree 3 turns twice at most. */
    override fun extremes(axis: Vec3): List<Double> {
        val rise = { t: Double -> derivative(t) dot axis }
        return basis.samples.zipWithNext().mapNotNull { (a, b) ->
            val (ra, rb) = rise(a) to rise(b)
            when {
                ra == 0.0 -> a.takeIf { it > from }
                (ra < 0.0) != (rb < 0.0) && rb != 0.0 -> monotoneRoot(rise, a, b)
                else -> null
            }
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other == this

    /**
     * The parameters dividing the curve from [from] up to [to] into chords, as many to each smooth stretch as
     * [perPiece] counts ([chords]): a crease between them is always one of the parameters, since a chord across a
     * corner of the curve would cut the corner off. Within a stretch each chord takes an even share of that count, not
     * of the parameter: where the parameter runs fast or the curve bends more, the chords are shorter in it.
     */
    internal fun division(from: Double, to: Double, perPiece: (Double, Double) -> Double): List<Double> =
        listOf(from) + (listOf(from) + basis.creases.filter { it > from && it < to } + to).zipWithNext().flatMap { (a, b) ->
            // Cut finer than the count needs: between two cuts the chords are placed as if the curve asked evenly.
            val cuts = listOf(a) + cuts(a, b).zipWithNext().flatMap { (low, high) -> (1..FINER).map { low + (high - low) * it / FINER } }
            val needs = needs(cuts, perPiece)
            // How many chords the stretch asks for up to each of its cuts.
            val reached = needs.runningFold(0.0, Double::plus)
            // As many chords as were counted ([divisions]), from the curve's bend over its wider cuts.
            val pieces = max(1.0, ceil(chords(a, b, perPiece))).toInt()
            (1 until pieces).map { piece ->
                val target = reached.last() * piece / pieces
                val cut = reached.indexOfLast { it <= target }.coerceAtMost(needs.lastIndex)
                val share = if (needs[cut] > 0.0) ((target - reached[cut]) / needs[cut]).coerceIn(0.0, 1.0) else 0.0
                cuts[cut] + (cuts[cut + 1] - cuts[cut]) * share
            } + b
        }

    /** How many chords [division] makes, counted before any is made: a count past any mesh's use is refused, not built. */
    internal fun divisions(from: Double, to: Double, perPiece: (Double, Double) -> Double): Double = (
        listOf(from) + basis.creases.filter {
            it > from && it < to
        } + to
        ).zipWithNext { a, b -> max(1.0, ceil(chords(a, b, perPiece))) }.sum()

    /**
     * The sum of [perPiece] over the curve from [from] to [to], cut at its spread of parameters, each piece given by its
     * chord's length and the most it bends at its ends and middle.
     */
    internal fun chords(from: Double, to: Double, perPiece: (Double, Double) -> Double): Double = needs(cuts(from, to), perPiece).sum()

    /** What [perPiece] counts for the curve between each of [cuts] and the next. */
    private fun needs(cuts: List<Double>, perPiece: (Double, Double) -> Double): List<Double> = cuts.zipWithNext { a, b ->
        val bend = listOf(a, (a + b) / 2, b).maxOf { t -> jet(t).let { bending(it.first, it.second).length } }
        perPiece(point(a).distanceTo(point(b)), bend)
    }

    /** The parameters from [from] to [to] with the curve's spread of parameters between them: each stretch is smooth and short. */
    internal fun cuts(from: Double, to: Double): List<Double> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val ordered = listOf(low) + basis.samples.filter { it > low && it < high } + high
        return if (from <= to) ordered else ordered.asReversed()
    }

    private companion object {
        const val NEAREST_STEPS = 24

        /** As many steps between two of the curve's spread of parameters as its chords are placed by. */
        const val FINER = 4
    }
}

/**
 * A B-spline surface of [degreeU] by [degreeV] over its knots, drawn towards its [net] of control points, `net[i][j]`
 * the i-th along u and j-th along v; with [weights], one for each point, it is rational (a NURBS surface). It is
 * evaluated from its definition, never refitted. Where its first and last rows of points along u are the same it
 * closes on itself in u, and u repeats after the knots' span. It has no plane to scan it by: a face on it is located
 * by its parameters.
 */
data class BSplineSurface(
    val degreeU: Int,
    val degreeV: Int,
    val knotsU: List<Double>,
    val knotsV: List<Double>,
    val net: List<List<Vec3>>,
    val weights: List<List<Double>>? = null,
) : Surface {
    private val basisU = Basis(degreeU, knotsU)
    private val basisV = Basis(degreeV, knotsV)

    init {
        if (net.size != basisU.count || net.any { it.size != basisV.count }) {
            fail(FailureKind.INVALID_INPUT, "a B-spline surface's net has ${basisU.count} by ${basisV.count} control points for its knots")
        }
        if (weights != null &&
            weights.size != net.size
        ) {
            fail(FailureKind.INVALID_INPUT, "a rational B-spline has one weight for each control point")
        }
        weights?.forEach { checkWeights(it, basisV.count) }
    }

    /** The parameters its knots span along u. */
    val spanU: ClosedFloatingPointRange<Double> get() = basisU.from..basisU.to

    /** The parameters its knots span along v. */
    val spanV: ClosedFloatingPointRange<Double> get() = basisV.from..basisV.to

    private val closedU = net.first().indices.all { j ->
        net.first()[j].distanceTo(net.last()[j]) <= Tolerance.DEFAULT.linear && weights?.let { it.first()[j] == it.last()[j] } != false
    }

    override val periodU: Double? get() = if (closedU) basisU.to - basisU.from else null

    private class Value(val point: Vec3, val du: Vec3, val dv: Vec3)

    /** The point at [uv] and its derivatives along u and v, the rational surface's by the quotient rule. */
    private fun evaluate(uv: Vec2, beforeU: Boolean = false, beforeV: Boolean = false): Value {
        if (beforeU || beforeV) return evaluated(uv, beforeU, beforeV)
        return lastValue?.takeIf { it.first == uv }?.second ?: evaluated(uv, beforeU = false, beforeV = false).also { lastValue = uv to it }
    }

    /**
     * The last parameters evaluated, with what they gave: a nearest point once found is asked for its point, its
     * normal and its derivatives in turn.
     */
    private var lastValue: Pair<Vec2, Value>? = null

    private fun evaluated(uv: Vec2, beforeU: Boolean, beforeV: Boolean): Value {
        val sum = sums(uv, 1, beforeU, beforeV)
        val (a, w) = sum(0, 0)
        val (au, wu) = sum(1, 0)
        val (av, wv) = sum(0, 1)
        val point = a / w
        return Value(point, (au - point * wu) / w, (av - point * wv) / w)
    }

    /**
     * The sums at [uv] of the control points and of their weights, each under the basis functions derived so many
     * times along u and along v, up to [order] times along either; at a knot, of the piece it starts, or with
     * [beforeU] or [beforeV] of the piece it ends.
     */
    private fun sums(uv: Vec2, order: Int, beforeU: Boolean = false, beforeV: Boolean = false): (Int, Int) -> Pair<Vec3, Double> {
        val u = if (closedU && (uv.x < basisU.from || uv.x > basisU.to)) wrapped(uv.x, basisU.from, basisU.to - basisU.from) else uv.x
        val (spanU, spanV) = basisU.span(u, beforeU) to basisV.span(uv.y, beforeV)
        val (inU, inV) = basisU.at(u, spanU, order) to basisV.at(uv.y, spanV, order)
        return { alongU, alongV -> weighted(inU[alongU], spanU - degreeU, inV[alongV], spanV - degreeV) }
    }

    /**
     * The control points from row [row] and column [column] on, each weighted by its functions [alongU] and [alongV]
     * and its own weight, summed, with the sum of those weights. Every point and distance on the surface comes
     * through here, so it adds in place.
     */
    private fun weighted(alongU: DoubleArray, row: Int, alongV: DoubleArray, column: Int): Pair<Vec3, Double> {
        val sum = DoubleArray(HOMOGENEOUS)
        for (i in alongU.indices) {
            val points = net[row + i]
            val own = weights?.get(row + i)
            for (j in alongV.indices) {
                val w = alongU[i] * alongV[j] * (own?.get(column + j) ?: 1.0)
                val point = points[column + j]
                sum[0] += point.x * w
                sum[1] += point.y * w
                sum[2] += point.z * w
                sum[WEIGHT] += w
            }
        }
        return Vec3(sum[0], sum[1], sum[2]) to sum[WEIGHT]
    }

    /**
     * How the surface bends at a point: its derivatives [du] and [dv] there and how its unit normal turns, as the
     * matrix [turn] taking a step along the surface, in parts of du and dv, to the normal's change in the same parts.
     */
    private class Bending(val point: Vec3, val du: Vec3, val dv: Vec3, val normal: Vec3, val metric: Matrix2, val turn: Matrix2)

    /** The second derivatives by the quotient rule; the normal turns against the surface's bend towards it (Weingarten). */
    private fun bending(uv: Vec2): Bending {
        val sum = sums(uv, 2)
        val (a, w) = sum(0, 0)
        val (au, wu) = sum(1, 0)
        val (av, wv) = sum(0, 1)
        val (auu, wuu) = sum(2, 0)
        val (auv, wuv) = sum(1, 1)
        val (avv, wvv) = sum(0, 2)
        val point = a / w
        val du = (au - point * wu) / w
        val dv = (av - point * wv) / w
        val duu = (auu - du * (2.0 * wu) - point * wuu) / w
        val duv = (auv - du * wv - dv * wu - point * wuv) / w
        val dvv = (avv - dv * (2.0 * wv) - point * wvv) / w
        val normal = (du cross dv).normalized()
        val metric = Matrix2(du dot du, du dot dv, du dot dv, dv dot dv)
        val second = Matrix2(duu dot normal, duv dot normal, duv dot normal, dvv dot normal)
        return Bending(point, du, dv, normal, metric, metric.inverse() * second * -1.0)
    }

    /** The larger of the two principal curvatures at [uv], whichever way each bends. */
    internal fun curvature(uv: Vec2): Double = bending(uv).turn.let { turn ->
        val mean = (turn.a + turn.d) / 2.0
        abs(mean) + sqrt(maxOf(0.0, mean * mean - turn.determinant))
    }

    /** How sharply the surface bends at each of a spread of its points; without bound where the net folds or closes to a point. */
    private val bends: List<Pair<Vec3, Double>> by lazy {
        seeds.map { (uv, point) -> point to curvature(uv).let { if (it.isNaN()) Double.POSITIVE_INFINITY else it } }
    }

    /** The furthest apart two neighbours of that spread of points lie: every point of the surface is this near one of them. */
    private val spread: Double by lazy {
        spreadValues.indices.maxOf { i ->
            spreadValues[i].indices.maxOf { j ->
                val here = spreadValues[i][j].point
                maxOf(
                    if (i > 0) here.distanceTo(spreadValues[i - 1][j].point) else 0.0,
                    if (j > 0) here.distanceTo(spreadValues[i][j - 1].point) else 0.0,
                )
            }
        }
    }

    /**
     * A bound taken for the principal curvatures of the surface's points within [reach] of [p]: the most among those
     * of a spread of its points that lie that near, or near enough to stand for one that does, and half as much again.
     * It is measured, not proven: a surface that bends far more sharply between those points than at any of them
     * would escape it.
     */
    internal fun curvatureBound(p: Vec3, reach: Double): Double =
        (bends.filter { it.first.distanceTo(p) <= reach + spread }.maxOfOrNull { it.second } ?: bends.maxOf { it.second }) * BEND_MARGIN

    /**
     * The second derivatives of the signed distance at [p]: how the normal at the nearest point turns as [p] moves.
     * A step of [p] is a step along the surface and the normal's own turn over the distance besides, so the turn seen
     * from [p] is the surface's own with that taken out.
     */
    internal fun distanceHessian(p: Vec3): Matrix3 {
        val at = bending(parameters(p))
        val distance = (p - at.point) dot at.normal
        val seen = at.turn * (Matrix2.IDENTITY + at.turn * distance).inverse() * at.metric.inverse()
        val sides = listOf(at.du, at.dv)
        return listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).fold(Matrix3.ZERO) { sum, (i, j) ->
            sum +
                Matrix3.outer(sides[i], sides[j]) * seen[i, j]
        }
    }

    override fun point(uv: Vec2): Vec3 = evaluate(uv).point

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = evaluate(uv).let { it.du to it.dv }

    /**
     * The unit normal, the derivatives crossed. Where a side of the net is one point they cross to nothing: the normal
     * there is the one just inside, towards the middle of the parameters.
     */
    override fun normal(uv: Vec2): Vec3 {
        val cross = derivatives(uv).let { (du, dv) -> du cross dv }
        if (cross.length > 0.0) return cross.normalized()
        val middle = Vec2((basisU.from + basisU.to) / 2, (basisV.from + basisV.to) / 2)
        return derivatives(uv + (middle - uv) * INSIDE_STEP).let { (du, dv) -> (du cross dv).normalized() }
    }

    /**
     * The surface at a spread of its parameters, a row for each along u: its seeds, its speeds and its bend are all
     * read from these, each point evaluated once.
     */
    private val spreadValues: List<List<Value>> by lazy {
        basisU.samples.map { u -> basisV.samples.map { v -> evaluated(Vec2(u, v), beforeU = false, beforeV = false) } }
    }

    private val seeds: List<Pair<Vec2, Vec3>> by lazy {
        basisU.samples.flatMapIndexed { i, u -> basisV.samples.mapIndexed { j, v -> Vec2(u, v) to spreadValues[i][j].point } }
    }

    /** [seeds] in a tree: a file's surface can have thousands. */
    private val seedTree: BoxTree by lazy { BoxTree(seeds.map { Aabb(it.second, it.second) }) }

    /** The last point whose parameters were found, with them: its distance, normal and bending are asked for in turn. */
    private var last: Pair<Vec3, Vec2>? = null

    /**
     * The parameters of the point nearest [p]: the nearest of a spread of the surface's points, refined within its
     * smooth piece ([within]), and within its neighbours if a crease or the seam of a surface closed in u is near; where
     * a search ends at a crease or the seam, the piece beyond is searched from there. The nearest is kept. A search
     * that ran across a crease would be led by the wrong side's slope.
     */
    override fun parameters(p: Vec3): Vec2 = last?.takeIf { it.first == p }?.second ?: nearest(p).also { last = p to it }

    private fun nearest(p: Vec3): Vec2 {
        val start = seeds[checkNotNull(seedTree.nearest(p) { seeds[it].second.distanceTo(p) })].first
        val alongU = basisU.stretchesNear(start.x) + when {
            !closedU -> emptyList()
            start.x - basisU.from <= basisU.reach -> listOf(basisU.stretches.lastIndex to basisU.to)
            basisU.to - start.x <= basisU.reach -> listOf(0 to basisU.from)
            else -> emptyList()
        }
        return alongU
            .flatMap { (i, u) -> basisV.stretchesNear(start.y).map { (j, v) -> Piece(i, j) to Vec2(u, v) } }
            .map { (piece, from) -> settled(p, piece, within(piece, p, from), MAX_HOPS) }
            .minBy { point(it).distanceTo(p) }
    }

    /** A smooth piece of the surface: a stretch between creases along u and one along v. */
    private data class Piece(val u: Int, val v: Int)

    private tailrec fun settled(p: Vec3, piece: Piece, uv: Vec2, hops: Int): Vec2 {
        val gap = point(uv).distanceTo(p)
        val beyond = neighbours(piece, uv).takeIf { hops > 0 }.orEmpty()
            .map { (next, from) -> next to within(next, p, from) }
            .minByOrNull { point(it.second).distanceTo(p) }
            ?.takeIf { nearer(point(it.second).distanceTo(p), gap) }
            ?: return uv
        return settled(p, beyond.first, beyond.second, hops - 1)
    }

    /** The pieces that share the side of [piece] that [uv] lies on, each with the parameters of the same point in it. */
    private fun neighbours(piece: Piece, uv: Vec2): List<Pair<Piece, Vec2>> {
        val (rangeU, rangeV) = basisU.stretches[piece.u] to basisV.stretches[piece.v]
        val lastU = basisU.stretches.lastIndex
        return listOfNotNull(
            when {
                uv.x == rangeU.start && piece.u > 0 -> piece.copy(u = piece.u - 1) to uv
                uv.x == rangeU.start && closedU -> piece.copy(u = lastU) to Vec2(basisU.to, uv.y)
                uv.x == rangeU.endInclusive && piece.u < lastU -> piece.copy(u = piece.u + 1) to uv
                uv.x == rangeU.endInclusive && closedU -> piece.copy(u = 0) to Vec2(basisU.from, uv.y)
                else -> null
            },
            when {
                uv.y == rangeV.start && piece.v > 0 -> piece.copy(v = piece.v - 1) to uv
                uv.y == rangeV.endInclusive && piece.v < basisV.stretches.lastIndex -> piece.copy(v = piece.v + 1) to uv
                else -> null
            },
        )
    }

    /**
     * The parameters of the point of [piece] nearest [p], found from [start] by Gauss–Newton steps, none longer than
     * the spread between the surface's samples, kept within the piece and read from its side at its ends, until a
     * step no longer moves them.
     */
    private fun within(piece: Piece, p: Vec3, start: Vec2): Vec2 {
        val steps = generateSequence(start) { stepped(piece, p, it) }.take(NEAREST_STEPS + 1).zipWithNext()
        val settled = steps.firstOrNull { (from, to) ->
            abs(to.x - from.x) <= SETTLED * basisU.reach && abs(to.y - from.y) <= SETTLED * basisV.reach
        }
        return settled?.second ?: steps.last().second
    }

    private fun stepped(piece: Piece, p: Vec3, uv: Vec2): Vec2 {
        val (rangeU, rangeV) = basisU.stretches[piece.u] to basisV.stretches[piece.v]
        val value = evaluate(uv, beforeU = uv.x >= rangeU.endInclusive, beforeV = uv.y >= rangeV.endInclusive)
        val miss = p - value.point
        val (a, b, c) = Triple(value.du dot value.du, value.du dot value.dv, value.dv dot value.dv)
        val (r, s) = (miss dot value.du) to (miss dot value.dv)
        val determinant = a * c - b * b
        val step = when {
            determinant > 0.0 -> Vec2((c * r - b * s) / determinant, (a * s - b * r) / determinant)
            // Along a side closed to a point one derivative vanishes: the other still leads.
            else -> Vec2(if (a > 0.0) r / a else 0.0, if (c > 0.0) s / c else 0.0)
        }
        return Vec2(
            (uv.x + step.x.coerceIn(-basisU.reach, basisU.reach)).coerceIn(rangeU.start, rangeU.endInclusive),
            (uv.y + step.y.coerceIn(-basisV.reach, basisV.reach)).coerceIn(rangeV.start, rangeV.endInclusive),
        )
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { (p - point(it)) dot normal(it) }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    override fun scan(level: Double): Scan =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a path across a B-spline surface is not built yet; it is located by its parameters")

    override fun scanLevel(uv: Vec2): Double = uv.x

    /**
     * Moved by [transform]: its control points moved, which moves every point of it alike. A reflection would turn the
     * normal, the derivatives crossed, round; u run the other way turns it back.
     */
    override fun transformed(transform: Transform): BSplineSurface {
        val moved = net.map { it.map(transform::point) }
        return if (transform.reflects) {
            BSplineSurface(degreeU, degreeV, basisU.reversedKnots(), knotsV, moved.reversed(), weights?.reversed())
        } else {
            copy(net = moved)
        }
    }

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other == this

    /** How fast the surface's points move with u, in the mean over a spread of them: the scale of a chart of it along u. */
    internal val speedU: Double by lazy { spreadValues.flatten().map { it.du.length }.average() }

    /** How fast the surface's points move with v, in the mean over a spread of them. */
    internal val speedV: Double by lazy { spreadValues.flatten().map { it.dv.length }.average() }

    /**
     * Each pair of neighbours of a spread of the surface's points, those along u and those along v: how far apart they
     * lie, and how far their normals.
     */
    private val turns: Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>> by lazy {
        val (us, vs) = basisU.samples to basisV.samples
        // Where the derivatives cross to nothing, at a side closed to a point, the normal is asked for as ever.
        val normals = spreadValues.mapIndexed { i, row ->
            row.mapIndexed { j, at -> (at.du cross at.dv).let { if (it.length > 0.0) it.normalized() else normal(Vec2(us[i], vs[j])) } }
        }
        val turn = { i: Int, j: Int, k: Int, l: Int ->
            spreadValues[i][j].point.distanceTo(spreadValues[k][l].point) to normals[i][j].distanceTo(normals[k][l])
        }
        us.indices.drop(1).flatMap { i -> vs.indices.map { j -> turn(i - 1, j, i, j) } } to
            vs.indices.drop(1).flatMap { j -> us.indices.map { i -> turn(i, j - 1, i, j) } }
    }

    /**
     * How sharply the surface bends, measured between neighbours of a spread of its points as the turn of the normal
     * over the distance: a guide to how finely a mesh of it is cut, which the mesh then checks, and no proven bound.
     * Neighbours no further apart than [least] are left out: where a side of the net closes to a point, or nearly, they
     * lie as near as rounding and their normals any way at all, and a bend read from them would be without bound.
     */
    internal fun bend(least: Double): Double = maxOf(bendAlongU(least), bendAlongV(least))

    /** How sharply the surface bends along u, as [bend] measures it: between neighbours along u alone. */
    internal fun bendAlongU(least: Double): Double = turns.first.filter { it.first > least }.maxOfOrNull { it.second / it.first } ?: 0.0

    /** How sharply the surface bends along v, as [bend] measures it: between neighbours along v alone. */
    internal fun bendAlongV(least: Double): Double = turns.second.filter { it.first > least }.maxOfOrNull { it.second / it.first } ?: 0.0

    /**
     * The surface as its smooth pieces, one for each stretch between creases along u and along v, each a surface of
     * its own over the same points: itself where it has no crease.
     */
    internal val smoothPieces: List<BSplineSurface> by lazy {
        val (alongU, alongV) = basisU.slices() to basisV.slices()
        if (parted !== this) {
            parted.smoothPieces
        } else if (alongU.size == 1 && alongV.size == 1) {
            listOf(this)
        } else {
            alongU.flatMap { (inU, row) ->
                alongV.map { (inV, column) ->
                    val (rows, columns) = (row until row + inU.size - degreeU - 1) to (column until column + inV.size - degreeV - 1)
                    BSplineSurface(
                        degreeU,
                        degreeV,
                        inU,
                        inV,
                        net.slice(rows).map {
                            it.slice(columns)
                        },
                        weights?.slice(rows)?.map { it.slice(columns) },
                    )
                }
            }
        }
    }

    /** The curves along which the surface's smooth pieces meet: at each crease, the row or column of control points it passes through. */
    internal val creaseCurves: List<BSplineCurve> by lazy {
        if (parted !== this) {
            parted.creaseCurves
        } else {
            (listOf(0).filter { seamTurns } + basisU.slices().drop(1).map { it.second })
                .map { row -> BSplineCurve(degreeV, knotsV, net[row], weights?.get(row)) } +
                basisV.slices().drop(1).map { (_, column) ->
                    BSplineCurve(degreeU, knotsU, net.map { it[column] }, weights?.map { it[column] })
                }
        }
    }

    /**
     * Whether the surface may turn a corner at [uv]: on a crease along either parameter, or on a seam that turns. It has
     * two tangent planes there, and directions from the point are told apart only by its parameters.
     */
    internal fun mayTurnAt(uv: Vec2): Boolean {
        val u = if (closedU) wrapped(uv.x, basisU.from, basisU.to - basisU.from) else uv.x
        val onSeam = seamTurns && minOf(u - basisU.from, basisU.to - u) <= AT_KNOT * (basisU.to - basisU.from)
        return onSeam ||
            basisU.creases.any { abs(it - u) <= AT_KNOT * (basisU.to - basisU.from) } ||
            basisV.creases.any { abs(it - uv.y) <= AT_KNOT * (basisV.to - basisV.from) }
    }

    /** Whether the surface, closed in u, turns a corner along its seam: its normals either side of the seam differ. */
    private val seamTurns: Boolean by lazy {
        closedU &&
            basisV.samples.any { v -> (normal(Vec2(basisU.from, v)) cross normal(Vec2(basisU.to, v))).length > Tolerance.DEFAULT.angular }
    }

    /**
     * The surface with a crease along u to part it by. One closed in u that turns a corner along its seam, with no
     * crease along u, would be a single piece meeting itself at the corner, where nothing says which of its two ends a
     * point beyond the corner is nearest. It is the same surface with a knot written [degreeU] times at the break
     * nearest the middle of its span, so that each of its pieces has one end at the seam.
     */
    private val parted: BSplineSurface by lazy {
        if (!seamTurns || basisU.creases.isNotEmpty()) {
            this
        } else {
            val middle = (basisU.from + basisU.to) / 2
            val at = basisU.breaks.drop(1).dropLast(1).minByOrNull { abs(it - middle) } ?: middle
            (basisU.multiplicity(at) until degreeU).fold(this) { surface, _ -> surface.withKnotAlongU(at) }
        }
    }

    /** The same surface with one more knot at [t] along u: its rows of control points remade, in their weights' space. */
    private fun withKnotAlongU(t: Double): BSplineSurface {
        val lifted = net.indices.map { i -> net[i].indices.map { j -> (weights?.get(i)?.get(j) ?: 1.0).let { net[i][j] * it to it } } }
        val remade = basisU.inserting(t).mapIndexed { i, share ->
            val (here, before) = lifted.getOrNull(i).takeIf { share > 0.0 } to lifted.getOrNull(i - 1).takeIf { share < 1.0 }
            when {
                before == null -> checkNotNull(here)
                here == null -> before
                else -> here.zip(before) { (p, w), (q, x) -> p * share + q * (1.0 - share) to w * share + x * (1.0 - share) }
            }
        }
        return BSplineSurface(
            degreeU,
            degreeV,
            (knotsU + t).sorted(),
            knotsV,
            remade.map { row -> row.map { (p, w) -> p / w } },
            weights?.let { remade.map { row -> row.map { it.second } } },
        )
    }

    /** The parameters where the surface's pieces meet along u, the span's ends among them. */
    internal val breaksU: List<Double> get() = basisU.breaks

    /** The parameters where the surface's pieces meet along v, the span's ends among them. */
    internal val breaksV: List<Double> get() = basisV.breaks

    /** A box holding the whole surface over its knots' span: with positive weights it lies within its control points' hull. */
    internal val box: Aabb by lazy {
        val points = net.flatten()
        points.drop(1).fold(Aabb(points.first(), points.first()), Aabb::including)
    }

    /**
     * The surface's pieces each in a box, in a tree: a piece lies within the hull of the control points that draw it,
     * their weights positive, so what passes none of the boxes passes clear of the surface.
     */
    private val pieceTree: BoxTree by lazy {
        BoxTree(
            basisU.pieces.flatMap { i ->
                basisV.pieces.map { j ->
                    val points = (i - degreeU..i).flatMap { net[it].subList(j - degreeV, j + 1) }
                    points.drop(1).fold(Aabb(points.first(), points.first()), Aabb::including)
                }
            },
        )
    }

    /**
     * Whether the segment from [origin] along unit [direction] for [length] may come within [margin] of the surface:
     * false proves it does not, with no search of the surface.
     */
    internal fun mayMeet(origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean =
        pieceTree.meeting(origin, direction, length, margin).isNotEmpty()

    private companion object {
        const val NEAREST_STEPS = 24
        const val INSIDE_STEP = 1e-9
        const val BEND_MARGIN = 1.5
        const val HOMOGENEOUS = 4
        const val WEIGHT = 3

        /** A step this small a share of the spread between samples has settled: the next would be its square. */
        const val SETTLED = 1e-12

        /** As many pieces as a search may go on into: more than any point's nearest lies beyond. */
        const val MAX_HOPS = 8

        /** How near a knot a parameter is on it, as a share of the knots' span. */
        const val AT_KNOT = 1e-9
    }
}

/** A 2 × 2 matrix by its rows, `a b` over `c d`: steps along a surface in parts of its two derivatives. */
private class Matrix2(val a: Double, val b: Double, val c: Double, val d: Double) {
    val determinant: Double get() = a * d - b * c

    operator fun times(other: Matrix2) =
        Matrix2(a * other.a + b * other.c, a * other.b + b * other.d, c * other.a + d * other.c, c * other.b + d * other.d)

    operator fun times(scale: Double) = Matrix2(a * scale, b * scale, c * scale, d * scale)

    operator fun plus(other: Matrix2) = Matrix2(a + other.a, b + other.b, c + other.c, d + other.d)

    operator fun get(row: Int, column: Int): Double = if (row == 0) (if (column == 0) a else b) else (if (column == 0) c else d)

    fun inverse(): Matrix2 = determinant.let { Matrix2(d / it, -b / it, -c / it, a / it) }

    companion object {
        val IDENTITY = Matrix2(1.0, 0.0, 0.0, 1.0)
    }
}

/** A B-spline surface has no offset of its own kind, so no ball rolls on it yet. */
internal fun BSplineSurface.notOffset(): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "blends across B-spline surfaces are not built yet",
    listOf(net.first().first()),
)
