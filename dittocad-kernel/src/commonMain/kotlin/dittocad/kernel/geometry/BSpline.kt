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
import kotlin.math.round
import kotlin.math.sqrt

/**
 * The basis functions of [degree] over a knot vector, each knot written as often as it counts: at a parameter only
 * `degree + 1` of them are not zero, those ending at the parameter's [span].
 */
internal class Basis(val degree: Int, knots: List<Double>) {
    private val knots = knots.toDoubleArray()

    /** How many functions there are: as many as control points along this direction. */
    val count = knots.size - degree - 1

    /** How many functions are not zero at a parameter. */
    val width = degree + 1

    init {
        if (degree < 1) fail(FailureKind.INVALID_INPUT, "a B-spline's degree is at least 1")
        if (count <= degree) fail(FailureKind.INVALID_INPUT, "a B-spline of degree $degree needs at least ${degree + 1} control points")
        if (knots.zipWithNext().any { (a, b) -> b < a }) fail(FailureKind.INVALID_INPUT, "a B-spline's knots never decrease")
        if (knots[count] <= knots[degree]) fail(FailureKind.INVALID_INPUT, "a B-spline's knots span no parameters")
    }

    val from = this.knots[degree]
    val to = this.knots[count]

    /** How often each knot is written, counted in one pass: a file's surface has hundreds, and each was counted among them all. */
    private val written: Map<Double, Int> = knots.groupingBy { it }.eachCount()

    /** The parameters where the pieces meet, the domain's ends among them. */
    val breaks: List<Double> = knots.subList(degree, count + 1).distinct()

    /** The pieces, each as the index of the knot it starts at: control points `it - degree` to `it` draw it. */
    val pieces: List<Int> = (degree until count).filter { this.knots[it] < this.knots[it + 1] }

    /** Parameters spread through every piece, [SAMPLES_PER_PIECE] to each, from which a search starts. */
    val samples: List<Double> =
        breaks.zipWithNext { a, b -> (0 until SAMPLES_PER_PIECE).map { a + (b - a) * it / SAMPLES_PER_PIECE } }.flatten() + to

    /** The places in [samples] of those spread through [piece], counted from the first: the last piece's with the domain's end. */
    fun samplesOf(piece: Int): IntRange =
        piece * SAMPLES_PER_PIECE..(piece + 1) * SAMPLES_PER_PIECE - (if (piece == pieces.lastIndex) 0 else 1)

    /** The places in [samples] of the two ends of [piece]. */
    fun endsOf(piece: Int): Pair<Int, Int> = piece * SAMPLES_PER_PIECE to (piece + 1) * SAMPLES_PER_PIECE

    /** The places in [samples] a bend is measured between: every one, or the ends alone of pieces that are each straight. */
    val stations: List<Int> = samples.indices.filter { degree > 1 || it % SAMPLES_PER_PIECE == 0 }

    /** The widest gap between [samples]: no search moves further in one step. */
    val reach: Double = breaks.zipWithNext { a, b -> (b - a) / SAMPLES_PER_PIECE }.max()

    /**
     * The parameters inside the domain where the pieces need only meet, a knot written as often as the degree or more:
     * the curve or surface may turn a corner there, or only change its speed.
     */
    val creases: List<Double> = breaks.drop(1).dropLast(1).filter { multiplicity(it) >= degree }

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
    fun multiplicity(t: Double): Int = written[t] ?: 0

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
     * The functions not zero at a parameter, those of the piece [span], and their derivatives there: [get] gives the
     * d-th derivative of function `span - degree + j`.
     */
    class Functions(val span: Int, private val values: DoubleArray, private val width: Int) {
        operator fun get(derived: Int, j: Int): Double = values[derived * width + j]
    }

    /**
     * The functions not zero at [t] and their derivatives there up to [order]; at a knot those of the piece it starts,
     * or with [before] of the piece it ends. Each degree's values come from the degree below (Cox–de Boor), and each
     * derivative from the derivative before it of the degree below.
     */
    fun at(t: Double, order: Int, before: Boolean = false): Functions {
        val span = span(t, before)
        // Row q holds the q + 1 functions of degree q that are not zero in the piece.
        val table = DoubleArray(width * width)
        table[0] = 1.0
        for (q in 1..degree) {
            val row = q * width
            for (j in 0..q) {
                val i = span - q + j
                val rising = if (j > 0) (t - knots[i]) / (knots[i + q] - knots[i]) * table[row - width + j - 1] else 0.0
                val falling = if (j < q) (knots[i + q + 1] - t) / (knots[i + q + 1] - knots[i + 1]) * table[row - width + j] else 0.0
                table[row + j] = rising + falling
            }
        }
        val values = DoubleArray((order + 1) * width)
        table.copyInto(values, 0, degree * width, degree * width + width)
        // The d-th derivatives start as the values of the degree d below and are raised a degree at a time, in place.
        for (d in 1..minOf(order, degree)) {
            table.copyInto(values, d * width, (degree - d) * width, (degree - d) * width + degree - d + 1)
            for (q in degree - d + 1..degree) raise(values, d * width, q, span)
        }
        return Functions(span, values, width)
    }

    /** The q functions of degree `q - 1` at [row] of [values] become the q + 1 derivatives of those of degree [q], last first. */
    private fun raise(values: DoubleArray, row: Int, q: Int, span: Int) {
        for (j in q downTo 0) {
            val i = span - q + j
            val rising = if (j > 0) values[row + j - 1] / (knots[i + q] - knots[i]) else 0.0
            val falling = if (j < q) values[row + j] / (knots[i + q + 1] - knots[i + 1]) else 0.0
            values[row + j] = q * (rising - falling)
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

    private val xs = DoubleArray(points.size) { points[it].x }
    private val ys = DoubleArray(points.size) { points[it].y }
    private val zs = DoubleArray(points.size) { points[it].z }
    private val ws = weights?.toDoubleArray()

    private class Jet(val point: Vec3, val first: Vec3, val second: Vec3)

    /** How many times the curve has been evaluated: the work asked of it, the same on every machine. */
    var evaluations = 0L
        private set

    /**
     * The sums at [t] of the control points and of their weights, each under the basis functions derived up to
     * [order] times: x, y, z and the weight for each derivative in turn. Every point of the curve comes through here.
     */
    private fun sums(t: Double, order: Int, before: Boolean = false): DoubleArray {
        evaluations++
        val functions = basis.at(t, order, before)
        val sums = DoubleArray((order + 1) * HOMOGENEOUS)
        for (d in 0..order) {
            var x = 0.0
            var y = 0.0
            var z = 0.0
            var weight = 0.0
            for (j in 0..degree) {
                val index = functions.span - degree + j
                val w = functions[d, j] * (ws?.get(index) ?: 1.0)
                x += xs[index] * w
                y += ys[index] * w
                z += zs[index] * w
                weight += w
            }
            sums[d * HOMOGENEOUS] = x
            sums[d * HOMOGENEOUS + 1] = y
            sums[d * HOMOGENEOUS + 2] = z
            sums[d * HOMOGENEOUS + WEIGHT] = weight
        }
        return sums
    }

    private fun DoubleArray.sum(derived: Int): Vec3 = (derived * HOMOGENEOUS).let { Vec3(this[it], this[it + 1], this[it + 2]) }

    private fun DoubleArray.weight(derived: Int) = this[derived * HOMOGENEOUS + WEIGHT]

    /** The point at [t] and the first two derivatives there, the rational curve's by the quotient rule. */
    private fun jet(t: Double, before: Boolean = false): Jet {
        val sums = sums(t, 2, before)
        val w = sums.weight(0)
        val point = sums.sum(0) / w
        val first = (sums.sum(1) - point * sums.weight(1)) / w
        val second = (sums.sum(2) - first * (2.0 * sums.weight(1)) - point * sums.weight(2)) / w
        return Jet(point, first, second)
    }

    /** The curve's point at a parameter and its derivative there. */
    private class Moving(val t: Double, val point: Vec3, val derivative: Vec3)

    /** The last parameter the derivative was asked at, with the point found on the way: an edge's point is asked for with its tangent. */
    private var moving: Moving? = null

    override fun point(t: Double): Vec3 = moving?.takeIf { it.t == t }?.point ?: sums(t, 0).let { it.sum(0) / it.weight(0) }

    override fun derivative(t: Double): Vec3 = (moving?.takeIf { it.t == t } ?: moved(t).also { moving = it }).derivative

    private fun moved(t: Double): Moving {
        val sums = sums(t, 1)
        val w = sums.weight(0)
        val point = sums.sum(0) / w
        return Moving(t, point, (sums.sum(1) - point * sums.weight(1)) / w)
    }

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

    /**
     * Newton's method on the distance to [p] from [t], kept within one smooth [stretch] and read from its side at its
     * ends, until a step no longer moves it: the next would be that step's square.
     */
    private tailrec fun within(stretch: Int, p: Vec3, t: Double, steps: Int = NEAREST_STEPS): Double {
        if (steps == 0) return t
        val next = stepped(stretch, p, t)
        return if (abs(next - t) <= SETTLED * basis.reach) next else within(stretch, p, next, steps - 1)
    }

    private fun stepped(stretch: Int, p: Vec3, t: Double): Double {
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
        return (t + step.coerceIn(-basis.reach, basis.reach)).coerceIn(range.start, range.endInclusive)
    }

    override fun transformed(transform: Transform) = BSplineCurve(degree, knots, points.map(transform::point), weights)

    /** Where the height along [axis] turns between two of a spread of parameters; a piece of degree 3 turns twice at most. */
    override fun extremes(axis: Vec3): List<Double> = extremesKnown[axis] ?: extremesAlong(axis).also { extremesKnown += axis to it }

    /** The extremes along each axis asked for yet: every scan across a flat face and each edge's box ask along the same few. */
    private var extremesKnown: Map<Vec3, List<Double>> = emptyMap()

    /**
     * A piece whose control points only rise along the axis, or only fall, rises or falls all along: it turns nowhere and
     * is not evaluated, and neither is one whose control points are level. Where one such piece ends and what follows
     * goes the other way, the curve turns at the knot between. Only the other pieces are searched between their samples.
     */
    private fun extremesAlong(axis: Vec3): List<Double> {
        val rises = HashMap<Int, Double>()
        val rise = { t: Double -> derivative(t) dot axis }
        val riseAt = { sample: Int -> rises.getOrPut(sample) { rise(basis.samples[sample]) } }
        val heights = points.takeIf { weights == null }?.map { it dot axis }
        val trends = basis.pieces.map { span -> heights?.let { trend((span - degree until span).map { at -> it[at + 1] - it[at] }) } }
        return basis.pieces.indices.flatMap { piece ->
            val (first, next) = basis.endsOf(piece)
            val trend = trends[piece] ?: return@flatMap (first until next).mapNotNull { at ->
                val (ra, rb) = riseAt(at) to riseAt(at + 1)
                when {
                    ra == 0.0 -> basis.samples[at].takeIf { it > from }
                    (ra < 0.0) != (rb < 0.0) && rb != 0.0 -> monotoneRoot(rise, basis.samples[at], basis.samples[at + 1], ra, rb)
                    else -> null
                }
            }
            val after = if (piece == basis.pieces.lastIndex) 0.0 else trends[piece + 1] ?: riseAt(next)
            listOfNotNull(basis.samples[next].takeIf { trend * after < 0.0 })
        }
    }

    /** Which way steps that are all [rises] go: 1.0 where every one rises, -1.0 where every one falls, 0.0 where all are level, else null. */
    private fun trend(rises: List<Double>): Double? = when {
        rises.all { it > 0.0 } -> 1.0
        rises.all { it < 0.0 } -> -1.0
        rises.all { it == 0.0 } -> 0.0
        else -> null
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other == this

    /**
     * The curve from [from] up to [to] measured for its chords, once: as many to each smooth stretch between its creases
     * as [perPiece] counts over the stretch's spread of parameters. A crease is always an end of a chord, since a chord
     * across a corner of the curve would cut the corner off.
     */
    internal inner class Chords(private val from: Double, to: Double, private val perPiece: (Double, Double) -> Double) {
        private val asked = Asked()

        /** Each stretch as its spread of parameters, with what the curve asks for between each and the next. */
        private val stretches: List<Pair<List<Double>, List<Double>>> = (listOf(from) + basis.creases.filter { it > from && it < to } + to)
            .zipWithNext { a, b -> cuts(a, b).let { it to needs(it, perPiece, asked) } }

        /** How many chords [division] makes, counted before any is made: a count past any mesh's use is refused, not built. */
        val count: Double = stretches.sumOf { (_, needs) -> max(1.0, ceil(needs.sum())) }

        /**
         * The parameters the chords end at. Within a stretch each chord takes an even share of what was counted, not of
         * the parameter: where the parameter runs fast or the curve bends more, the chords are shorter in it.
         */
        fun division(): List<Double> = listOf(from) + stretches.flatMap { (wide, counted) ->
            // Where more than one chord is asked for the cut is finer: between two cuts the chords are placed as if the curve asked evenly.
            val cuts = wide.take(1) + wide.zipWithNext().zip(counted).flatMap { (ends, need) ->
                (1..if (need > 1.0) FINER else 1).let { finer -> finer.map { ends.first + (ends.second - ends.first) * it / finer.last } }
            }
            val needs = needs(cuts, perPiece, asked)
            // How many chords the stretch asks for up to each of its cuts.
            val reached = needs.runningFold(0.0, Double::plus)
            val pieces = max(1.0, ceil(counted.sum())).toInt()
            (1 until pieces).map { piece ->
                val target = reached.last() * piece / pieces
                // What is reached never falls, so the last cut reached by the target is found by halving.
                val cut = (-reached.binarySearch { if (it <= target) -1 else 1 } - 2).coerceAtMost(needs.lastIndex)
                val share = if (needs[cut] > 0.0) ((target - reached[cut]) / needs[cut]).coerceIn(0.0, 1.0) else 0.0
                cuts[cut] + (cuts[cut + 1] - cuts[cut]) * share
            } + wide.last()
        }
    }

    /** The parameters dividing the curve from [from] up to [to] into chords, as many as [perPiece] counts ([Chords]). */
    internal fun division(from: Double, to: Double, perPiece: (Double, Double) -> Double): List<Double> =
        Chords(from, to, perPiece).division()

    /**
     * The sum of [perPiece] over the curve from [from] to [to], cut at its spread of parameters, each piece given by its
     * chord's length and the most it bends at its ends and middle.
     */
    internal fun chords(from: Double, to: Double, perPiece: (Double, Double) -> Double): Double =
        needs(cuts(from, to), perPiece, Asked()).sum()

    /** The curve's point at a parameter and how much it bends there. */
    private class Bent(val point: Vec3, val bend: Double)

    /**
     * The curve at each parameter one division asks after, evaluated the first time: a cut is the end of one piece and
     * the start of the next, and a wide cut's middle is one of the finer cuts.
     */
    private inner class Asked {
        private val known = HashMap<Double, Bent>()

        fun at(t: Double): Bent = known.getOrPut(t) { jet(t).let { Bent(it.point, bending(it.first, it.second).length) } }
    }

    /** What [perPiece] counts for the curve between each of [cuts] and the next, from what was [asked] at their ends and middles. */
    private fun needs(cuts: List<Double>, perPiece: (Double, Double) -> Double, asked: Asked): List<Double> = cuts.zipWithNext { a, b ->
        val (start, middle, end) = Triple(asked.at(a), asked.at((a + b) / 2), asked.at(b))
        perPiece(start.point.distanceTo(end.point), maxOf(start.bend, middle.bend, end.bend))
    }

    /**
     * The furthest the curve's point moves to a unit of its parameter, null for a rational curve: a polynomial one's
     * derivative is a B-spline a degree lower through its control points' differences over their knots' spans, and
     * lies within their hull.
     */
    internal val speedLimit: Double? by lazy {
        if (weights != null) {
            null
        } else {
            (0 until points.size - 1).maxOf { degree * points[it].distanceTo(points[it + 1]) / (knots[it + degree + 1] - knots[it + 1]) }
        }
    }

    /** The parameters from [from] to [to] with the knots between them where the curve's pieces meet: each stretch is one piece. */
    internal fun pieces(from: Double, to: Double): List<Double> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val ordered = listOf(low) + basis.breaks.filter { it > low && it < high } + high
        return if (from <= to) ordered else ordered.asReversed()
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
        const val HOMOGENEOUS = 4
        const val WEIGHT = 3

        /** A step this small a share of the spread between samples has settled. */
        const val SETTLED = 1e-12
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
        val sums = sums(uv, 1, beforeU, beforeV)
        val w = sums.weight(0, 0)
        val point = sums.sum(0, 0) / w
        return Value(point, (sums.sum(1, 0) - point * sums.weight(1, 0)) / w, (sums.sum(0, 1) - point * sums.weight(0, 1)) / w)
    }

    /**
     * How many times the surface has been evaluated, and the pieces made of it that are asked in its stead: the work
     * asked of it, the same on every machine.
     */
    val evaluations: Long get() = asked + made().sumOf { it.evaluations }

    private var asked = 0L

    /** The surfaces made of this one so far and asked in its stead: the surface parted, or else its smooth pieces. */
    private fun made(): List<BSplineSurface> = when {
        partedOnce.isInitialized() && parted !== this -> listOf(parted)
        piecesOnce.isInitialized() -> smoothPieces.filter { it !== this }
        else -> emptyList()
    }

    private val columns = net.first().size
    private val xs = DoubleArray(net.size * columns) { net[it / columns][it % columns].x }
    private val ys = DoubleArray(net.size * columns) { net[it / columns][it % columns].y }
    private val zs = DoubleArray(net.size * columns) { net[it / columns][it % columns].z }
    private val ws = weights?.let { rows -> DoubleArray(net.size * columns) { rows[it / columns][it % columns] } }

    /**
     * The sums at [uv] of the control points and of their weights, each under the basis functions derived so many
     * times along u and along v, up to [order] times in all, read by [sum] and [weight]; at a knot, of the piece it
     * starts, or with [beforeU] or [beforeV] of the piece it ends.
     */
    private fun sums(uv: Vec2, order: Int, beforeU: Boolean = false, beforeV: Boolean = false): DoubleArray {
        val u = if (closedU && (uv.x < basisU.from || uv.x > basisU.to)) wrapped(uv.x, basisU.from, basisU.to - basisU.from) else uv.x
        asked++
        val inU = basisU.at(u, order, beforeU)
        val inV = basisV.at(uv.y, order, beforeV)
        val sums = DoubleArray(DERIVED * DERIVED * HOMOGENEOUS)
        for (alongU in 0..order) {
            for (alongV in 0..order - alongU) weigh(inU, alongU, inV, alongV, sums)
        }
        return sums
    }

    /**
     * The control points under the functions [inU] derived [alongU] times and [inV] derived [alongV] times, each
     * weighted by its own weight too, summed [into] their place, with the sum of those weights. Every point and
     * distance on the surface comes through here, so it adds in place.
     */
    private fun weigh(inU: Basis.Functions, alongU: Int, inV: Basis.Functions, alongV: Int, into: DoubleArray) {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var weight = 0.0
        for (i in 0..degreeU) {
            val start = (inU.span - degreeU + i) * columns + inV.span - degreeV
            val along = inU[alongU, i]
            for (j in 0..degreeV) {
                val w = along * inV[alongV, j] * (ws?.get(start + j) ?: 1.0)
                x += xs[start + j] * w
                y += ys[start + j] * w
                z += zs[start + j] * w
                weight += w
            }
        }
        val at = (alongU * DERIVED + alongV) * HOMOGENEOUS
        into[at] = x
        into[at + 1] = y
        into[at + 2] = z
        into[at + WEIGHT] = weight
    }

    private fun DoubleArray.sum(alongU: Int, alongV: Int): Vec3 =
        ((alongU * DERIVED + alongV) * HOMOGENEOUS).let { Vec3(this[it], this[it + 1], this[it + 2]) }

    private fun DoubleArray.weight(alongU: Int, alongV: Int): Double = this[(alongU * DERIVED + alongV) * HOMOGENEOUS + WEIGHT]

    /**
     * How the surface bends at a point: its derivatives [du] and [dv] there and how its unit normal turns, as the
     * matrix [turn] taking a step along the surface, in parts of du and dv, to the normal's change in the same parts.
     */
    private class Bending(val point: Vec3, val du: Vec3, val dv: Vec3, val normal: Vec3, val metric: Matrix2, val turn: Matrix2)

    /** The point at parameters, its derivatives there and its second derivatives. */
    private class Curved(val point: Vec3, val du: Vec3, val dv: Vec3, val duu: Vec3, val duv: Vec3, val dvv: Vec3)

    /** The second derivatives by the quotient rule, at a knot as [sums] reads it. */
    private fun curved(uv: Vec2, beforeU: Boolean = false, beforeV: Boolean = false): Curved {
        val sums = sums(uv, 2, beforeU, beforeV)
        val w = sums.weight(0, 0)
        val (wu, wv) = sums.weight(1, 0) to sums.weight(0, 1)
        val point = sums.sum(0, 0) / w
        val du = (sums.sum(1, 0) - point * wu) / w
        val dv = (sums.sum(0, 1) - point * wv) / w
        val duu = (sums.sum(2, 0) - du * (2.0 * wu) - point * sums.weight(2, 0)) / w
        val duv = (sums.sum(1, 1) - du * wv - dv * wu - point * sums.weight(1, 1)) / w
        val dvv = (sums.sum(0, 2) - dv * (2.0 * wv) - point * sums.weight(0, 2)) / w
        return Curved(point, du, dv, duu, duv, dvv)
    }

    /** The normal turns against the surface's bend towards it (Weingarten). */
    private fun bending(uv: Vec2): Bending = curved(uv).let { at ->
        val normal = (at.du cross at.dv).normalized()
        val metric = Matrix2(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val second = Matrix2(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal)
        Bending(at.point, at.du, at.dv, normal, metric, metric.inverse() * second * -1.0)
    }

    /** The larger of the two principal curvatures at [uv], whichever way each bends. */
    internal fun curvature(uv: Vec2): Double = bending(uv).turn.let { turn ->
        val mean = (turn.a + turn.d) / 2.0
        abs(mean) + sqrt(maxOf(0.0, mean * mean - turn.determinant))
    }

    /** How sharply the surface bends at each of a spread of its points; without bound where the net folds or closes to a point. */
    private val bends: List<Pair<Vec3, Double>> by lazy {
        basisU.samples.flatMapIndexed { i, u ->
            basisV.samples.mapIndexed { j, v ->
                spreadValues[i][j].point to
                    curvature(Vec2(u, v)).let { if (it.isNaN()) Double.POSITIVE_INFINITY else it }
            }
        }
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
    internal fun curvatureBound(p: Vec3, reach: Double): Double = (reach + spread).let { near ->
        (bendTree.largest(p, near) { at -> bends[at].takeIf { it.first.distanceTo(p) <= near }?.second } ?: sharpest) * BEND_MARGIN
    }

    /** That spread of points in a tree: the few near a point are found without measuring to every one, thousands on a file's surface. */
    private val bendTree: BoxTree by lazy { BoxTree(bends.map { Aabb(it.first, it.first) }) }

    /** The sharpest bend at any of them. */
    private val sharpest: Double by lazy { bends.maxOf { it.second } }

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

    /**
     * The gradient of the signed distance at [p]: the normal at the nearest point, and past a border more. Out there the
     * nearest point runs along the border as [p] moves, and the normal it carries turns with it: by that turn, over how
     * far [p] lies out along the surface's slope, the distance changes besides.
     */
    internal fun distanceGradient(p: Vec3): Vec3 {
        val uv = parameters(p)
        val pastU = periodU == null && (uv.x <= spanU.start || uv.x >= spanU.endInclusive)
        val pastV = uv.y <= spanV.start || uv.y >= spanV.endInclusive
        if (pastU == pastV) return normal(uv)
        val at = curved(uv)
        val cross = at.du cross at.dv
        if (cross.length == 0.0) return normal(uv)
        val normal = cross.normalized()
        val (along, bend) = if (pastU) at.dv to at.dvv else at.du to at.duu
        val (across, mixed) = (if (pastU) at.du else at.dv) to at.duv
        val offset = p - at.point
        val (e, f, g) = Triple(along dot along, along dot across, across dot across)
        val (a, b) = (offset dot along) to (offset dot across)
        val inAlong = (g * a - f * b) / (e * g - f * f)
        val inAcross = (e * b - f * a) / (e * g - f * f)
        val turned = -(inAlong * (normal dot bend) + inAcross * (normal dot mixed))
        return normal + along * (turned / (e - (offset dot bend)))
    }

    /** The parameters its columns close over, where every row of the net ends at the point it starts from. */
    private val periodV: Double? by lazy {
        (basisV.to - basisV.from).takeIf { net.all { row -> row.first().distanceTo(row.last()) <= Tolerance.DEFAULT.linear } }
    }

    /**
     * Whether the nearest points to [p] and [q] lie as near along the surface as through space: the difference of their
     * parameters, carried by the slopes at either, reaches no more than [JOINED] times as far as the points lie apart.
     * Where it reaches further the surface comes round near itself, as a thread's turns do, and they lie on parts of it
     * with a gap between.
     */
    internal fun joined(p: Vec3, q: Vec3): Boolean {
        val (a, b) = parameters(p) to parameters(q)
        val across = Vec2(shortWay(b.x - a.x, periodU), shortWay(b.y - a.y, periodV))
        val along = listOf(a, b).minOf { derivatives(it).let { (du, dv) -> (du * across.x + dv * across.y).length } }
        return along <= JOINED * point(a).distanceTo(point(b))
    }

    /** The [difference] of two parameters, the short way round where they close over a [period]. */
    private fun shortWay(difference: Double, period: Double?): Double =
        period?.let { difference - it * round(difference / it) } ?: difference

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

    /** The surface at each of a spread of its parameters, `[i * rows + j]`, evaluated the first time it is asked for. */
    private val spreadKnown: Array<Value?> by lazy { arrayOfNulls(basisU.samples.size * basisV.samples.size) }

    /** The surface at the [i]-th of its spread of parameters along u and the [j]-th along v. */
    private fun spreadAt(i: Int, j: Int): Value = (i * basisV.samples.size + j).let { at ->
        spreadKnown[at]
            ?: evaluated(Vec2(basisU.samples[i], basisV.samples[j]), beforeU = false, beforeV = false).also { spreadKnown[at] = it }
    }

    /** The surface at the whole spread of its parameters, a row for each along u: its speeds and its bend are read from these. */
    private val spreadValues: List<List<Value>> by lazy {
        basisU.samples.indices.map { i -> basisV.samples.indices.map { j -> spreadAt(i, j) } }
    }

    /**
     * The parameters a search for [p] starts from: the nearest to it of the spread of the surface's points. Only the
     * pieces whose control points come as near as that are evaluated ([pieceTree]): a file's surface has thousands of
     * pieces, and a point near its border is asked after far more often than one of its middle.
     */
    private fun nearestSeed(p: Vec3): Pair<Vec2, Double> {
        val across = basisV.pieces.size
        var clear = Double.POSITIVE_INFINITY
        val piece = checkNotNull(
            pieceTree.nearest(p) { at ->
                seedIn(at / across, at % across, p).second.also { clear = minOf(clear, it - coverOf(at / across, at % across)) }
            },
        )
        return seedIn(piece / across, piece % across, p).first to maxOf(clear, 0.0)
    }

    /** How far a point of each piece may lie from the nearest its search starts from, `[a * pieces along v + b]`, once asked for. */
    private val coverKnown: Array<Double?> by lazy { arrayOfNulls(basisU.pieces.size * basisV.pieces.size) }

    /**
     * How far a point of the [a]-th piece along u and the [b]-th along v may lie from the nearest of the spread of
     * points, or of the lines, its search starts from ([seedIn]): a gap of that spread along u and one along v, where
     * half of each would reach the nearest. It is measured between neighbours of the spread, as [spread] is.
     */
    private fun coverOf(a: Int, b: Int): Double = (a * basisV.pieces.size + b).let { at ->
        coverKnown[at] ?: run {
            val (rows, columns) = basisU.endsOf(a).let { it.first..it.second } to basisV.endsOf(b).let { it.first..it.second }
            val gap = { i: Int, j: Int, nextI: Int, nextJ: Int -> spreadAt(i, j).point.distanceTo(spreadAt(nextI, nextJ).point) }
            val alongU = { across: Iterable<Int> -> rows.zipWithNext().maxOf { (i, next) -> across.maxOf { j -> gap(i, j, next, j) } } }
            val alongV = { across: Iterable<Int> -> columns.zipWithNext().maxOf { (j, next) -> across.maxOf { i -> gap(i, j, i, next) } } }
            when {
                basisV.degree == 1 -> alongU(listOf(columns.first, columns.last))
                basisU.degree == 1 -> alongV(listOf(rows.first, rows.last))
                else -> alongU(columns) + alongV(rows)
            }
        }.also { coverKnown[at] = it }
    }

    /**
     * The nearest to [p] of the spread of points in the [a]-th piece along u and the [b]-th along v, with how far it is.
     * A piece straight one way is searched along the lines between its ends that way, which are the surface's own.
     */
    private fun seedIn(a: Int, b: Int, p: Vec3): Pair<Vec2, Double> = when {
        basisV.degree == 1 -> basisV.endsOf(b).let { (low, high) ->
            basisU.samplesOf(a).map { i -> onLine(seed(i, low), seed(i, high), p) }.minBy { it.second }
        }
        basisU.degree == 1 -> basisU.endsOf(a).let { (low, high) ->
            basisV.samplesOf(b).map { j -> onLine(seed(low, j), seed(high, j), p) }.minBy { it.second }
        }
        else -> nearestOfSpread(basisU.samplesOf(a), basisV.samplesOf(b), p)
    }

    /**
     * The first of the spread of points over [alongU] and [alongV] that none is nearer [p] than, with how far it is.
     * Every search for a point's parameters starts here, so it makes nothing but its answer.
     */
    private fun nearestOfSpread(alongU: IntRange, alongV: IntRange, p: Vec3): Pair<Vec2, Double> {
        var (nearestU, nearestV) = alongU.first to alongV.first
        var least = Double.POSITIVE_INFINITY
        for (i in alongU) {
            for (j in alongV) {
                val distance = spreadAt(i, j).point.distanceTo(p)
                if (distance < least) {
                    least = distance
                    nearestU = i
                    nearestV = j
                }
            }
        }
        return Vec2(basisU.samples[nearestU], basisV.samples[nearestV]) to least
    }

    /** The [i]-th of the spread of parameters along u and the [j]-th along v, with the surface's point there. */
    private fun seed(i: Int, j: Int): Pair<Vec2, Vec3> = Vec2(basisU.samples[i], basisV.samples[j]) to spreadAt(i, j).point

    /** The nearest to [p] of the straight line [from] one of the surface's points [to] another, with how far it is. */
    private fun onLine(from: Pair<Vec2, Vec3>, to: Pair<Vec2, Vec3>, p: Vec3): Pair<Vec2, Double> {
        val line = to.second - from.second
        val along = (line dot line).let { if (it > 0.0) (((p - from.second) dot line) / it).coerceIn(0.0, 1.0) else 0.0 }
        return from.first + (to.first - from.first) * along to (from.second + line * along).distanceTo(p)
    }

    /** A point whose nearest was found: the parameters of that, and a distance within which no point of the surface lies of it. */
    private class Found(val p: Vec3, val uv: Vec2, val clear: Double)

    /** The last point whose parameters were found, with them: its distance, normal and bending are asked for in turn. */
    private var last: Found? = null

    /**
     * The parameters of the point nearest [p]: the nearest of a spread of the surface's points, refined within its
     * smooth piece ([within]), and within its neighbours if a crease or the seam of a surface closed in u is near; where
     * a search ends at a crease or the seam, the piece beyond is searched from there. The nearest is kept. A search
     * that ran across a crease would be led by the wrong side's slope.
     */
    override fun parameters(p: Vec3): Vec2 = found(p).uv

    /**
     * A distance within which no point of the surface lies of [p]: each of its points lies within its piece's reach of
     * one of the spread its search starts from ([coverOf]), and none of those the search weighed is nearer [p] than
     * this and that reach; a piece it passed over lies further off whole, in its box.
     */
    internal fun clearance(p: Vec3): Double = found(p).clear

    private fun found(p: Vec3): Found = last?.takeIf { it.p == p } ?: nearest(p).also { last = it }

    private fun nearest(p: Vec3): Found {
        val (start, clear) = nearestSeed(p)
        val alongU = basisU.stretchesNear(start.x) + when {
            !closedU -> emptyList()
            start.x - basisU.from <= basisU.reach -> listOf(basisU.stretches.lastIndex to basisU.to)
            basisU.to - start.x <= basisU.reach -> listOf(0 to basisU.from)
            else -> emptyList()
        }
        val nearest = alongU
            .flatMap { (i, u) -> basisV.stretchesNear(start.y).map { (j, v) -> Piece(i, j) to Vec2(u, v) } }
            .map { (piece, from) -> settled(p, piece, within(piece, p, from), MAX_HOPS) }
            .minBy { point(it).distanceTo(p) }
        return Found(p, nearest, clear)
    }

    /** A smooth piece of the surface: a stretch between creases along u and one along v. */
    private data class Piece(val u: Int, val v: Int)

    private tailrec fun settled(p: Vec3, piece: Piece, uv: Vec2, hops: Int): Vec2 {
        val beside = neighbours(piece, uv).takeIf { hops > 0 }.orEmpty()
        if (beside.isEmpty()) return uv
        val gap = point(uv).distanceTo(p)
        val beyond = beside.map { (next, from) -> next to within(next, p, from) }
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
     * Where a search stands: the parameters [reached], how far the last step [moved] them as a share of the spread
     * between samples, that as a share of the step before ([rate]), and whether steps now count the surface's bend.
     */
    private class Search(val reached: Vec2, val moved: Double, val rate: Double, val bent: Boolean, val left: Int)

    /**
     * The parameters of the point of [piece] nearest [p], found from [start] by steps none longer than the spread between
     * the surface's samples, kept within the piece and read from its side at its ends, until a step no longer moves
     * them. A step takes the surface as flat (Gauss–Newton): towards a point on the surface each closes a greater share
     * than the last, towards one off a surface that bends the same share every time, the bend times the distance. Once
     * the share is no longer falling ([STEADY]) the steps after count the bend (Newton).
     */
    private fun within(piece: Piece, p: Vec3, start: Vec2): Vec2 =
        generateSequence(Search(start, 0.0, Double.POSITIVE_INFINITY, false, NEAREST_STEPS)) { at ->
            val next = stepped(piece, p, at.reached, at.bent)
            val moved = maxOf(abs(next.x - at.reached.x) / basisU.reach, abs(next.y - at.reached.y) / basisV.reach)
            val rate = moved / at.moved
            Search(next, moved, rate, at.bent || (moved < 1.0 && rate > STEADY * at.rate), at.left - 1)
        }.drop(1).first { it.moved <= SETTLED || it.left == 0 }.reached

    /**
     * A step held at a side of the piece takes the other parameter's best beside it: where the surface's lines are not
     * square to each other, the step free of the side would stop short along the side.
     */
    private fun stepped(piece: Piece, p: Vec3, uv: Vec2, bent: Boolean): Vec2 {
        val (rangeU, rangeV) = basisU.stretches[piece.u] to basisV.stretches[piece.v]
        val (beforeU, beforeV) = (uv.x >= rangeU.endInclusive) to (uv.y >= rangeV.endInclusive)
        val descent = if (bent) {
            curved(uv, beforeU, beforeV).let { at ->
                val miss = p - at.point
                descent(miss, at.du, at.dv, Matrix2(-(miss dot at.duu), -(miss dot at.duv), -(miss dot at.duv), -(miss dot at.dvv)))
            }
        } else {
            evaluate(uv, beforeU, beforeV).let { descent(p - it.point, it.du, it.dv, null) }
        }
        val free = descent.free()
        val (u, heldU) = held(rangeU, uv.x, free.x, basisU.reach)
        val (v, heldV) = held(rangeV, uv.y, if (heldU) descent.alongV(u - uv.x) else free.y, basisV.reach)
        return Vec2(if (heldV) held(rangeU, uv.x, descent.alongU(v - uv.y), basisU.reach).first else u, v)
    }

    /** Where a step from [at] ends, no longer than [reach] and kept within [range], and whether the range's end held it. */
    private fun held(range: ClosedFloatingPointRange<Double>, at: Double, step: Double, reach: Double): Pair<Double, Boolean> =
        (at + step.coerceIn(-reach, reach)).let { aimed -> aimed.coerceIn(range.start, range.endInclusive).let { it to (it != aimed) } }

    /**
     * The least squares of a step towards the point [miss] away, on a surface of slopes [du] and [dv]: those of the
     * flat surface, with what its [bend] adds where the sum still has a least value.
     */
    private fun descent(miss: Vec3, du: Vec3, dv: Vec3, bend: Matrix2?): Descent {
        val flat = Matrix2(du dot du, du dot dv, du dot dv, dv dot dv)
        return Descent(bend?.let { flat + it }?.takeIf { it.a > 0.0 && it.determinant > 0.0 } ?: flat, miss dot du, miss dot dv)
    }

    /** A step's least squares: the [slopes] it is taken down, and how far the point lies along u ([r]) and along v ([s]). */
    private class Descent(val slopes: Matrix2, val r: Double, val s: Double) {
        /** The step in both parameters at once. */
        fun free(): Vec2 = slopes.determinant.let { determinant ->
            when {
                determinant > 0.0 -> Vec2((slopes.d * r - slopes.b * s) / determinant, (slopes.a * s - slopes.b * r) / determinant)
                // Along a side closed to a point one derivative vanishes: the other still leads.
                else -> Vec2(alongU(0.0), alongV(0.0))
            }
        }

        /** The best step along u beside a step of [dv] along v. */
        fun alongU(dv: Double): Double = if (slopes.a > 0.0) (r - slopes.b * dv) / slopes.a else 0.0

        /** The best step along v beside a step of [du] along u. */
        fun alongV(du: Double): Double = if (slopes.d > 0.0) (s - slopes.b * du) / slopes.d else 0.0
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

    /**
     * Each pair of neighbours of a spread of the surface's points, those along u and those along v: how far apart they
     * lie, and how far their normals. Along a way its pieces are straight the spread is their ends alone.
     */
    private val turns: Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>> by lazy {
        val (us, vs) = basisU.stations to basisV.stations
        val values = us.map { i -> vs.map { j -> spreadAt(i, j) } }
        // Where the derivatives cross to nothing, at a side closed to a point, the normal is asked for as ever.
        val normals = values.mapIndexed { i, row ->
            row.mapIndexed { j, at -> (at.du cross at.dv).takeIf { it.length > 0.0 }?.normalized() ?: normal(seed(us[i], vs[j]).first) }
        }
        val turn = { i: Int, j: Int, k: Int, l: Int ->
            values[i][j].point.distanceTo(values[k][l].point) to normals[i][j].distanceTo(normals[k][l])
        }
        us.indices.drop(1).flatMap { i -> vs.indices.map { j -> turn(i - 1, j, i, j) } } to
            vs.indices.drop(1).flatMap { j -> us.indices.map { i -> turn(i, j - 1, i, j) } }
    }

    /**
     * One gap of the spread of the surface's parameters along u or v, [from] one of them [to] the next: the [length] of
     * the longest step between the surface's points across it, and the sharpest [bend] along it, the turn of the normal
     * over the distance between two neighbours of the spread: a guide to how finely a mesh of it is cut, which the mesh
     * then checks, and no proven bound. Neighbours no further apart than the least asked for are left out: where a side
     * of the net closes to a point, or nearly, they lie as near as rounding and their normals any way at all, and a bend
     * read from them would be without bound.
     */
    internal class Stride(val from: Double, val to: Double, val length: Double, val bend: Double)

    /**
     * The surface gap by gap of its spread along u: a surface a file fitted bends sharply in one place and hardly in the
     * next. With [along] only the gaps that reach it are given, and with [across] each is measured between the points
     * whose v lies in it or next beyond it: a face that is a small part of its surface is drawn by its own part's bend.
     */
    internal fun stridesAlongU(
        least: Double,
        along: ClosedFloatingPointRange<Double>? = null,
        across: ClosedFloatingPointRange<Double>? = null,
    ): List<Stride> = strides(basisU to along, basisV to across, turns.first.chunked(basisV.stations.size), least)

    /** The surface gap by gap of its spread along v, those that reach [along], each measured where u lies [across]. */
    internal fun stridesAlongV(
        least: Double,
        along: ClosedFloatingPointRange<Double>? = null,
        across: ClosedFloatingPointRange<Double>? = null,
    ): List<Stride> = strides(basisV to along, basisU to across, turns.second.chunked(basisU.stations.size), least)

    /**
     * The [gaps] along [own] basis, each a pair for every station of the [other], as strides: of the gaps that reach
     * the own range, or all where none does, measured at the other's stations in or next beyond its range.
     */
    private fun strides(
        own: Pair<Basis, ClosedFloatingPointRange<Double>?>,
        other: Pair<Basis, ClosedFloatingPointRange<Double>?>,
        gaps: List<List<Pair<Double, Double>>>,
        least: Double,
    ): List<Stride> {
        val samples = own.first.stations.map(own.first.samples::get)
        val beside = other.first.stations.map(other.first.samples::get).let { at ->
            val range = other.second ?: return@let at.indices.toList()
            at.indices.filter {
                at[minOf(it + 1, at.lastIndex)] >= range.start && at[maxOf(it - 1, 0)] <= range.endInclusive
            }.ifEmpty { at.indices.toList() }
        }
        val reached = own.second?.let { range ->
            gaps.indices.filter { samples[it + 1] >= range.start && samples[it] <= range.endInclusive }
        }
        return (reached?.ifEmpty { null } ?: gaps.indices).map { at ->
            val pairs = beside.map(gaps[at]::get)
            val bend = pairs.filter { it.first > least }.maxOfOrNull { it.second / it.first } ?: 0.0
            Stride(samples[at], samples[at + 1], pairs.maxOf { it.first }, bend)
        }
    }

    /**
     * The surface as its smooth pieces, one for each stretch between creases along u and along v, each a surface of
     * its own over the same points: itself where it has no crease.
     */
    internal val smoothPieces: List<BSplineSurface> get() = piecesOnce.value

    private val piecesOnce: Lazy<List<BSplineSurface>> = lazy {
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

    /**
     * The curves along which the surface's smooth pieces meet: at each crease, the row or column of control points it
     * passes through, and the seam of a surface closed in u that has pieces along u, whose first and last meet there
     * whether it turns a corner or not.
     */
    internal val creaseCurves: List<BSplineCurve> by lazy {
        if (parted !== this) {
            parted.creaseCurves
        } else {
            (listOf(0).filter { closedU && basisU.creases.isNotEmpty() } + basisU.slices().drop(1).map { it.second })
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
    private val parted: BSplineSurface get() = partedOnce.value

    private val partedOnce: Lazy<BSplineSurface> = lazy {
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

    /** Whether each piece is a polynomial along u at any v: the weights, where there are any, do not change along u. */
    internal val polynomialAlongU: Boolean by lazy { weights?.let { rows -> rows.all { it == rows.first() } } ?: true }

    /** Whether each piece is a polynomial along v at any u: the weights, where there are any, do not change along v. */
    internal val polynomialAlongV: Boolean by lazy { weights?.all { row -> row.all { it == row.first() } } ?: true }

    /** A box holding the whole surface over its knots' span: with positive weights it lies within its control points' hull. */
    internal val box: Aabb by lazy {
        val points = net.flatten()
        points.drop(1).fold(Aabb(points.first(), points.first()), Aabb::including)
    }

    /** A box the whole surface lies in: that of its control points, their weights positive. */
    internal val hull: Aabb by lazy { Aabb.of(net.flatten()) }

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

        /** As many derivatives along each parameter as [sums] has places for, the value itself among them. */
        const val DERIVED = 3

        /** A step this small a share of the spread between samples has settled: the next would be its square. */
        const val SETTLED = 1e-12

        /** As many pieces as a search may go on into: more than any point's nearest lies beyond. */
        const val MAX_HOPS = 8

        /** Nearest points this many times further apart along the surface than through space lie on parts of it apart. */
        const val JOINED = 2.0

        /** A step's share of the one before is no longer falling when it is this much of the last share or more. */
        const val STEADY = 0.5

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
