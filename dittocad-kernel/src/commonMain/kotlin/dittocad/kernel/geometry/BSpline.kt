package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.hasHolding
import dittocad.kernel.math.nearest
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.MovedCopies
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/** How many bases have worked out their pieces since the kernel was loaded: what a test counts that work by. */
internal object BasisWork {
    var prepared: Long = 0L

    /** The times a basis worked its functions out at a parameter, not taking those it kept there. */
    var filled: Long = 0L

    /** The times a curve was measured at a parameter for its chords: its point, how fast it moves and how much it bends. */
    var bent: Long = 0L
}

/** How many times the nearest point of a B-spline curve to another was searched for, over the process's life: counted, never timed. */
@kotlin.concurrent.Volatile
var splineNearestSought = 0L
    private set

/**
 * Stretches of a parameter end to end, stretch i from [start] to [end], read as numbers: a search reads its stretch's
 * ends at every step, and a range of doubles boxed each end each time it was read.
 */
internal class Stretches(bounds: List<Double>) {
    private val bounds = bounds.toDoubleArray()

    val size: Int get() = bounds.size - 1

    val lastIndex: Int get() = size - 1

    fun start(i: Int): Double = bounds[i]

    fun end(i: Int): Double = bounds[i + 1]

    /** [t] kept within stretch [i]. */
    fun held(i: Int, t: Double): Double = t.coerceIn(start(i), end(i))

    /** The stretches [t] lies in or within [reach] of, each with the parameter in it nearest [t]. */
    fun near(t: Double, reach: Double): List<Pair<Int, Double>> = (0 until size)
        .filter { t >= start(it) - reach && t <= end(it) + reach }
        .map { it to t.coerceIn(start(it), end(it)) }
}

/**
 * How often each of [knots], in order, is written, read by the number itself: a search asks at every step it takes
 * back across a knot, and a map keyed by numbers boxed each one asked.
 */
private class Written(knots: DoubleArray) {
    private val distinct = knots.distinct().sorted().toDoubleArray()
    private val counts = distinct.map { k -> knots.count { it.equals(k) } }.toIntArray()

    /** How often [t] is written, matched as a map's keys are, bit for bit. */
    fun of(t: Double): Int {
        var low = 0
        var high = distinct.lastIndex
        while (low <= high) {
            val middle = (low + high) / 2
            val order = distinct[middle].compareTo(t)
            when {
                order < 0 -> low = middle + 1
                order > 0 -> high = middle - 1
                else -> return counts[middle]
            }
        }
        return 0
    }
}

/**
 * These numbers kept as numbers, each read boxed as it is read: kept boxed, the RC buggy's bases' breaks and samples
 * took a box of 16 bytes and a reference of 4 each, 290 thousand of them at rest (2026-12-03).
 */
private fun List<Double>.unboxed(): List<Double> = toDoubleArray().asList()

/**
 * The basis functions of [degree] over a knot vector, each knot written as often as it counts: at a parameter only
 * `degree + 1` of them are not zero, those ending at the parameter's [span].
 */
internal class Basis(val degree: Int, knots: List<Double>) {
    /** Its knots, kept as numbers: what a curve reads them from. */
    val knots = knots.toDoubleArray()

    // What is worked out of the knots, worked out when first asked, each kept in a field of its own: a moved copy of a
    // surface asks for none of it. A lazy value each, and the function it held, took more than the values kept: the RC
    // buggy's bases held 390 thousand of them (2026-11-27). Two threads may both work one out; either result is the same.
    @Volatile
    private var writtenKept: Written? = null

    @Volatile
    private var breaksKept: List<Double>? = null

    @Volatile
    private var piecesKept: List<Int>? = null

    @Volatile
    private var samplesKept: List<Double>? = null

    @Volatile
    private var stationsKept: List<Int>? = null

    @Volatile
    private var reachKept: Double? = null

    @Volatile
    private var creasesKept: List<Double>? = null

    @Volatile
    private var stretchesKept: Stretches? = null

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

    /**
     * One over each gap between a knot and the one [q] on, `[q * knots + i]` for the i-th, for q up to the degree: every
     * function's value and derivative is weighed by those, and dividing was a fifth of a surface's evaluation.
     */
    private val overGaps = DoubleArray((degree + 1) * knots.size) { at ->
        val (q, i) = at / knots.size to at % knots.size
        if (q == 0 || i + q >= knots.size) 0.0 else 1.0 / (knots[i + q] - knots[i])
    }

    /** The last piece, as the index of the knot it starts at: the one the domain's end is in. */
    private val lastPiece = (count - 1 downTo degree).first { this.knots[it] < this.knots[it + 1] }

    /** How often each knot is written, counted in one pass: a file's surface has hundreds, and each was counted among them all. */
    private val written: Written get() = writtenKept ?: Written(this.knots).also { writtenKept = it }

    /** The parameters where the pieces meet, the domain's ends among them. */
    val breaks: List<Double> get() = breaksKept ?: run {
        BasisWork.prepared++
        this.knots.asList().subList(degree, count + 1).distinct().unboxed()
    }.also { breaksKept = it }

    /** The pieces, each as the index of the knot it starts at: control points `it - degree` to `it` draw it. */
    val pieces: List<Int> get() = piecesKept ?: (degree until count).filter { this.knots[it] < this.knots[it + 1] }.also { piecesKept = it }

    /**
     * How many of [samples] each piece has: [SAMPLES_PER_PIECE], or one to each degree above that. A piece of degree n
     * turns up to n - 1 times each way, and a tenth-degree patch's five points each way left whole hills between them:
     * a search started on the wrong one ran away to a corner.
     */
    val perPiece: Int = maxOf(SAMPLES_PER_PIECE, degree)

    /** Parameters spread through every piece, [perPiece] to each, from which a search starts. */
    val samples: List<Double> get() = samplesKept ?: (
        (breaks.zipWithNext { a, b -> (0 until perPiece).map { a + (b - a) * it / perPiece } }.flatten() + to).unboxed()
        ).also { samplesKept = it }

    /** The places in [samples] of those spread through [piece], counted from the first: the last piece's with the domain's end. */
    fun samplesOf(piece: Int): IntRange = piece * perPiece..(piece + 1) * perPiece - (if (piece == pieces.lastIndex) 0 else 1)

    /** The places in [samples] of the two ends of [piece]. */
    fun endsOf(piece: Int): Pair<Int, Int> = piece * perPiece to (piece + 1) * perPiece

    /** The places in [samples] a bend is measured between: every one, or the ends alone of pieces that are each straight. */
    val stations: List<Int> get() = stationsKept ?: samples.indices.filter { degree > 1 || it % perPiece == 0 }.also { stationsKept = it }

    /** The widest gap between [samples]: no search moves further in one step. */
    val reach: Double get() = reachKept ?: breaks.zipWithNext { a, b -> (b - a) / perPiece }.max().also { reachKept = it }

    /**
     * The parameters inside the domain where the pieces need only meet, a knot written as often as the degree or more:
     * the curve or surface may turn a corner there, or only change its speed.
     */
    val creases: List<Double> get() = creasesKept
        ?: breaks.drop(1).dropLast(1).filter { multiplicity(it) >= degree }.unboxed().also { creasesKept = it }

    /** The stretches between [creases], from the domain's start to its end: smooth within each. */
    val stretches: Stretches get() = stretchesKept ?: Stretches(listOf(from) + creases + to).also { stretchesKept = it }

    /**
     * Each stretch's own knots, clamped at both its ends, with the index of the first control point that draws it: at a
     * crease the curve or surface passes through a control point, the last of one stretch and the first of the next.
     */
    fun slices(at: List<Double> = creases): List<Pair<List<Double>, Int>> =
        (listOf(from) + at + to).zipWithNext { a, b -> a..b }.map { stretch ->
            val inner = knots.filter { it > stretch.start && it < stretch.endInclusive }
            (List(degree + 1) { stretch.start } + inner + List(degree + 1) { stretch.endInclusive }) to
                knots.indexOfLast { it == stretch.start } - degree
        }

    /** How often [t] is written among the knots. */
    fun multiplicity(t: Double): Int = written.of(t)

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
    fun stretchesNear(t: Double): List<Pair<Int, Double>> = stretches.near(t, reach)

    private var lastSpan = degree

    /**
     * The piece [t] lies in, as the index of the knot it starts at; a parameter outside the domain is in the nearest.
     * A knot is in the piece it starts, or with [before] in the piece it ends: the two differ in their derivatives.
     */
    fun span(t: Double, before: Boolean = false): Int {
        if (t >= to) return lastPiece
        val s = lastSpan
        if (s in degree..lastPiece) {
            val lo = knots[s]
            val hi = knots[s + 1]
            if (if (before) t > lo && t <= hi else t >= lo && t < hi) return s
        }
        var low = degree
        var high = count
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (knots[middle] < t || (!before && knots[middle] == t)) low = middle else high = middle
        }
        lastSpan = low
        return low
    }

    /**
     * The functions not zero at a parameter, those of the piece [span], and their derivatives there: [get] gives the
     * d-th derivative of function `span - degree + j`.
     */
    class Functions(val span: Int, private val values: DoubleArray, private val width: Int) {
        operator fun get(derived: Int, j: Int): Double = values[derived * width + j]
    }

    /** The functions not zero at [t] and their derivatives there up to [order] ([fill]), in an array of their own. */
    fun at(t: Double, order: Int, before: Boolean = false): Functions =
        DoubleArray((order + 1) * width).let { Functions(fill(t, order, before, it, 0), it, width) }

    /**
     * The functions not zero at [t] and their derivatives there up to [order], written [into] the [width] places from
     * [at] on for each in turn; at a knot those of the piece it starts, or with [before] of the piece it ends: the
     * piece is the answer. Each degree's values come from the degree below (Cox–de Boor), in the places of those, and
     * each derivative from the derivative before it of the degree below. Every evaluation of a curve or surface comes
     * through here, so it writes where it is told and makes no array of its own: a table of every degree's values for
     * each call was most of what a picked face's range of moves left behind it, gigabytes a second.
     */
    fun fill(t: Double, order: Int, before: Boolean, into: DoubleArray, at: Int): Int {
        val size = (order + 1) * width
        val existing = kept
        if (existing != null && existing.matches(t, before, size)) {
            existing.values.copyInto(into, at, 0, size)
            return existing.span
        }
        val span = worked(t, order, before, into, at)
        if (t == seenT && before == seenBefore) {
            val thread = evaluatingThread()
            (kept?.takeIf { it.owner === thread } ?: KeptFunctions(thread).also { kept = it }).keep(t, before, span).from(into, at, size)
        }
        seenT = t
        seenBefore = before
        return span
    }

    /**
     * The functions at a parameter asked for twice running, kept: a surface's points are asked along a line of one
     * parameter, the other held, and a quarter of every evaluation worked out again those it had just worked out. The
     * derivatives are worked out each the same whatever the [order] asked, so those of a higher order serve a lower.
     */
    private var kept: KeptFunctions? = null

    // The parameter last asked: a hint only, whether to keep the next. Read by several threads, it holds nothing kept.
    private var seenT = Double.NaN
    private var seenBefore = false

    /** [fill], worked out. */
    private fun worked(t: Double, order: Int, before: Boolean, into: DoubleArray, at: Int): Int {
        BasisWork.filled++
        val span = span(t, before)
        if (order <= 2 && workedLowDegree(t, order, span, into, at)) return span
        val derived = minOf(order, degree)
        into.fill(0.0, at, at + (order + 1) * width)
        into[at] = 1.0
        for (q in 1..degree) {
            // The d-th derivatives start as the values of the degree d below, kept before those are raised.
            if (degree - q + 1 <= derived) into.copyInto(into, at + (degree - q + 1) * width, at, at + q)
            // Each function of the degree below falls into the one in its place and rises into the next, over the same gap.
            var risen = 0.0
            for (r in 0 until q) {
                val i = span - q + r + 1
                val share = into[at + r] * overGaps[q * knots.size + i]
                into[at + r] = risen + (knots[i + q] - t) * share
                risen = (t - knots[i]) * share
            }
            into[at + q] = risen
        }
        for (d in 1..derived) {
            for (q in degree - d + 1..degree) raise(into, at + d * width, q, span)
        }
        return span
    }

    private fun workedLowDegree(t: Double, order: Int, span: Int, into: DoubleArray, at: Int): Boolean = when (degree) {
        1 -> {
            workedDegree1(t, order, span, into, at)
            true
        }
        2 -> {
            workedDegree2(t, order, span, into, at)
            true
        }
        DERIVED -> {
            workedDegree3(t, order, span, into, at)
            true
        }
        else -> false
    }

    private fun workedDegree1(t: Double, order: Int, span: Int, into: DoubleArray, at: Int) {
        val inv1 = overGaps[knots.size + span]
        into[at] = (knots[span + 1] - t) * inv1
        into[at + 1] = (t - knots[span]) * inv1
        if (order >= 1) {
            val d1 = at + width
            into[d1] = -inv1
            into[d1 + 1] = inv1
            if (order >= 2) {
                val d2 = d1 + width
                into[d2] = 0.0
                into[d2 + 1] = 0.0
            }
        }
    }

    private fun workedDegree2(t: Double, order: Int, span: Int, into: DoubleArray, at: Int) {
        val n = knots.size
        val k0 = knots[span - 1]
        val k1 = knots[span]
        val k2 = knots[span + 1]
        val k3 = knots[span + 2]
        val inv1 = overGaps[n + span]
        val inv20 = overGaps[2 * n + span - 1]
        val inv21 = overGaps[2 * n + span]
        val s0 = (k2 - t) * inv1 * inv20
        val s1 = (t - k1) * inv1 * inv21
        into[at] = (k2 - t) * s0
        into[at + 1] = (t - k0) * s0 + (k3 - t) * s1
        into[at + 2] = (t - k1) * s1
        if (order >= 1) {
            val d1 = at + width
            val two = 2.0
            into[d1] = -two * s0
            into[d1 + 1] = two * (s0 - s1)
            into[d1 + 2] = two * s1
            if (order >= 2) {
                val d2 = d1 + width
                val d20 = two * inv1 * inv20
                val d21 = two * inv1 * inv21
                into[d2] = d20
                into[d2 + 1] = -(d20 + d21)
                into[d2 + 2] = d21
            }
        }
    }

    private fun workedDegree3(t: Double, order: Int, span: Int, into: DoubleArray, at: Int) {
        val n = knots.size
        val step3 = degree
        val k0 = knots[span - 2]
        val k1 = knots[span - 1]
        val k2 = knots[span]
        val k3 = knots[span + 1]
        val k4 = knots[span + 2]
        val k5 = knots[span + step3]
        val inv1 = overGaps[n + span]
        val inv20 = overGaps[2 * n + span - 1]
        val inv21 = overGaps[2 * n + span]
        val inv30 = overGaps[step3 * n + span - 2]
        val inv31 = overGaps[step3 * n + span - 1]
        val inv32 = overGaps[step3 * n + span]
        val q0 = (k3 - t) * inv1 * inv20
        val q1 = (t - k2) * inv1 * inv21
        val r0 = (k3 - t) * q0 * inv30
        val r1 = ((t - k1) * q0 + (k4 - t) * q1) * inv31
        val r2 = (t - k2) * q1 * inv32
        into[at] = (k3 - t) * r0
        into[at + 1] = (t - k0) * r0 + (k4 - t) * r1
        into[at + 2] = (t - k1) * r1 + (k5 - t) * r2
        into[at + step3] = (t - k2) * r2
        if (order >= 1) {
            val d1 = at + width
            val scale1 = degree.toDouble()
            into[d1] = -scale1 * r0
            into[d1 + 1] = scale1 * (r0 - r1)
            into[d1 + 2] = scale1 * (r1 - r2)
            into[d1 + step3] = scale1 * r2
            if (order >= 2) {
                val d2 = d1 + width
                val scale2 = (degree * (degree - 1)).toDouble()
                val p0 = scale2 * q0 * inv30
                val p1 = scale2 * (q0 - q1) * inv31
                val p2 = scale2 * q1 * inv32
                into[d2] = p0
                into[d2 + 1] = -(p0 + p1)
                into[d2 + 2] = p1 - p2
                into[d2 + step3] = p2
            }
        }
    }

    /** The q functions of degree `q - 1` at [row] of [values] become the q + 1 derivatives of those of degree [q], last first. */
    private fun raise(values: DoubleArray, row: Int, q: Int, span: Int) {
        for (j in q downTo 0) {
            val i = span - q + j
            val rising = if (j > 0) values[row + j - 1] * overGaps[q * knots.size + i] else 0.0
            val falling = if (j < q) values[row + j] * overGaps[q * knots.size + i + 1] else 0.0
            values[row + j] = q * (rising - falling)
        }
    }

    /** The knots run the other way through the same domain. */
    fun reversedKnots(): List<Double> = knots.reversed().map { knots.first() + knots.last() - it }

    private companion object {
        const val SAMPLES_PER_PIECE = 4
    }
}

/**
 * The functions kept at a parameter ([Basis.fill]) by the thread that is their [owner]: rewritten in place by it, read
 * only by it, and taken for another's by any other thread, which keeps its own. A copy made each time a parameter was
 * asked twice running was a tenth of what a collision search left behind it.
 */
private class KeptFunctions(val owner: Any) {
    var t = Double.NaN
        private set
    var before = false
        private set
    var span = 0
        private set
    var size = 0
        private set
    var values = DoubleArray(0)
        private set

    /** Keeps the functions at [t], of the piece [span], on its side [before]; [from] says where they stand. */
    fun matches(t: Double, before: Boolean, size: Int): Boolean =
        this.t == t && this.before == before && this.size >= size && owner === evaluatingThread()

    fun keep(t: Double, before: Boolean, span: Int): KeptFunctions = apply {
        this.t = t
        this.before = before
        this.span = span
    }

    /** Copies in the [size] functions standing in [values] from [at]. */
    fun from(values: DoubleArray, at: Int, size: Int) {
        if (this.values.size < size) this.values = DoubleArray(size)
        values.copyInto(this.values, 0, at, at + size)
        this.size = size
    }
}

/**
 * An end of a piece moving this small a share of how it moves across the piece has all but stopped: its bend is no
 * measure of the piece's, and its slope leads no search away from it.
 */
private const val RESTING = 1e-3

/**
 * [t], or where it is the end [from] or [to] of a spline's parameters at which the spline comes to rest ([rests], at
 * each end), a step of [reach] in from it.
 */
private fun offRest(t: Double, from: Double, to: Double, reach: Double, rests: Pair<Boolean, Boolean>): Double = when {
    t <= from && rests.first -> minOf(t + reach, to)
    t >= to && rests.second -> maxOf(t - reach, from)
    else -> t
}

/**
 * Whether a spline comes to rest at each end of a row of control points, or of each of [rows] together: where the
 * first two from that end all but meet, beside [size], the spline's extent, its slope there is all but nothing.
 */
private fun restingEnds(rows: List<List<Vec3>>, size: Double): Pair<Boolean, Boolean> {
    val meet = { a: List<Vec3>, b: List<Vec3> -> a.indices.all { a[it].distanceTo(b[it]) <= RESTING * size } }
    return meet(rows[0], rows[1]) to meet(rows.last(), rows[rows.size - 2])
}

/** The nearest to [p] of the straight line [from] one of the surface's points [to] another, with how far it is. */
private fun onLine(from: Pair<Vec2, Vec3>, to: Pair<Vec2, Vec3>, p: Vec3): Pair<Vec2, Double> {
    val line = to.second - from.second
    val along = (line dot line).let { if (it > 0.0) (((p - from.second) dot line) / it).coerceIn(0.0, 1.0) else 0.0 }
    return from.first + (to.first - from.first) * along to (from.second + line * along).distanceTo(p)
}

/** Whether a point at distance [gap] is nearer than one at [other] by more than rounding makes of one point found twice. */
private fun nearer(gap: Double, other: Double): Boolean = gap < other * (1.0 - SAME_POINT)

/**
 * The least distance from [p] of a point of a curve beside [at], where its neighbours of the spread lie, [lower] and
 * [higher] where it has them: one reach along its unit tangent [axis], at most as far as the furthest of them, lies off
 * it by at most the most any of them does, in the share of the square of that reach. A surface's is laid out from its triangles ([fanLeast]).
 */
private fun leastBeside(p: Vec3, at: Vec3, lower: Vec3?, higher: Vec3?, axis: Vec3): Double = NearBeside(at, axis).also { near ->
    lower?.let(near::take)
    higher?.let(near::take)
}.least(p)

/**
 * [leastBeside] of the neighbours [take]n, about [at] and its unit [axis], worked out in numbers alone: asked of
 * thousands of points a second by a search for the nearest point, which made a list and a vector for each step of it:
 * most of the collision search's garbage.
 */
private class NearBeside(private val at: Vec3, private val axis: Vec3) {
    private var any = false
    private var reach = Double.NEGATIVE_INFINITY
    private var sag = Double.NEGATIVE_INFINITY

    fun take(n: Vec3) {
        any = true
        reach = maxOf(reach, n.distanceTo(at))
        sag = maxOf(sag, offLine(n.x - at.x, n.y - at.y, n.z - at.z, axis))
    }

    fun least(p: Vec3): Double {
        if (!any) throw NoSuchElementException("no point of the spread beside")
        val x = p.x - at.x
        val y = p.y - at.y
        val z = p.z - at.z
        // Along and off both shrink the further out a point beside lies: the least is at the furthest, a whole reach out.
        return length(maxOf(offPlane(x, y, z, axis) - reach, 0.0), maxOf(offLine(x, y, z, axis) - sag, 0.0))
    }
}

/** How far (x, y, z) lies off the plane square to the unit [axis]: along that axis. */
private fun offPlane(x: Double, y: Double, z: Double, axis: Vec3) = abs(x * axis.x + y * axis.y + z * axis.z)

/** How far (x, y, z) lies off the line along the unit [axis]. */
private fun offLine(x: Double, y: Double, z: Double, axis: Vec3): Double {
    val along = x * axis.x + y * axis.y + z * axis.z
    val ox = x - axis.x * along
    val oy = y - axis.y * along
    val oz = z - axis.z * along
    return sqrt(ox * ox + oy * oy + oz * oz)
}

/** A point whose nearest was found: the parameters of that, and a distance within which no point of the surface lies of it. */
private class FoundNearest(val p: Vec3, val uv: Vec2, val clear: Double)

/**
 * Where a search for a nearest may start, at [u] and [v], the least distance a point of the surface beside it may lie at
 * ([least]), and whether a step from it [heads] anywhere, to [headU] and [headV], its bend along u and along v read from
 * its neighbours: nowhere where that lies further than [MODEL_REACH] steps of the spread off, where the search ends at
 * a nearest that one of the spread nearer it heads for. Where it heads is modelled when first asked, and kept in
 * numbers: a point beside a thread's flank lays out hundreds of dips a search, and most are never asked.
 */
private abstract class Dip(val u: Double, val v: Double, val least: Double) {
    private var modelled = false
    private var anywhere = false
    var headU = Double.NaN
        private set
    var headV = Double.NaN
        private set

    val heads: Boolean
        get() {
            if (!modelled) {
                modelled = true
                model()
            }
            return anywhere
        }

    /** Where a step from it heads, once [model] finds it. */
    fun headsTo(u: Double, v: Double) {
        anywhere = true
        headU = u
        headV = v
    }

    /** Calls [headsTo] where a step from it heads, unless that is nowhere. */
    protected abstract fun model()

    /** Whether it starts where [other] does. */
    fun startsAt(other: Dip): Boolean = u.compareTo(other.u) == 0 && v.compareTo(other.v) == 0

    /** Whether one laid out before it starts where it does ([distinctStarts]). */
    var repeated = false
}

/**
 * Whether a search from this dip comes again to the point found at [u] and [v] on a surface of the bases [alongU] and
 * [alongV]: it heads within half a step of the spread of it, or half its own step, each way the surface bends.
 */
private fun Dip.comesTo(u: Double, v: Double, alongU: Basis, alongV: Basis): Boolean {
    check(heads)
    return (alongU.degree == 1 || headsNear(u, headU, this.u, alongU.reach)) &&
        (alongV.degree == 1 || headsNear(v, headV, this.v, alongV.reach))
}

/** Whether it starts beside [tried], within a step of the spread each way, and heads where that did ([comesTo]). */
private fun Dip.besides(tried: Dip, alongU: Basis, alongV: Basis): Boolean =
    abs(tried.u - u) <= alongU.reach && abs(tried.v - v) <= alongV.reach && comesTo(tried.headU, tried.headV, alongU, alongV)

/** Whether it [comesTo] any point [searched] found, read by place: an iterator was made for each dip asked. */
private fun Dip.comesToAny(searched: List<Pair<Vec2, Double>>, alongU: Basis, alongV: Basis): Boolean {
    for (k in searched.indices) if (searched[k].first.let { comesTo(it.x, it.y, alongU, alongV) }) return true
    return false
}

/** Whether it starts [besides] any of [tried]. */
private fun Dip.besidesAny(tried: List<Dip>, alongU: Basis, alongV: Basis): Boolean {
    for (k in tried.indices) if (besides(tried[k], alongU, alongV)) return true
    return false
}

/** Whether a step from [start] heading to [to] comes to [at]: within half a step of the spread, [reach], or half its own. */
private fun headsNear(at: Double, to: Double, start: Double, reach: Double): Boolean = abs(at - to) <= maxOf(reach, abs(to - start)) * HALF

/** Dips least first, those equally least in the order laid out. */
private val BY_LEAST = Comparator<Dip> { a, b -> a.least.compareTo(b.least) }

/** Dips in the order of their starts, along u then along v, those starting alike in the order laid out. */
private val BY_START = Comparator<Dip> { a, b ->
    val alongU = a.u.compareTo(b.u)
    if (alongU != 0) alongU else a.v.compareTo(b.v)
}

/**
 * These dips less each that starts where one laid out before it does, in place. Two pieces share the points of the
 * spread along their common side: each of those is a dip of both.
 */
private fun MutableList<Dip>.distinctStarts(): MutableList<Dip> = apply {
    if (size < 2) return@apply
    val byStart = toTypedArray().apply { sortWith(BY_START) }
    for (k in 1 until byStart.size) if (byStart[k].startsAt(byStart[k - 1])) byStart[k].repeated = true
    removeAll { it.repeated }
}

/** A [Dip] modelled by [heading]. */
private class HeadingDip(u: Double, v: Double, least: Double, private val heading: () -> Vec2?) : Dip(u, v, least) {
    override fun model() {
        heading()?.let { headsTo(it.x, it.y) }
    }
}

/**
 * The last few points whose parameters were found on a surface, with them. A point's distance, normal and bending are
 * asked for in turn, and a curve walked along the surface asks them where it stands, where it set out and where it
 * steps to, turn about: with only the last one kept, each of those was searched for four times a step.
 */
private class CurveQuery(val curve: BSplineCurve, val point: Vec3) {
    override fun equals(other: Any?): Boolean = other is CurveQuery && curve === other.curve && point == other.point

    override fun hashCode(): Int = curve.hashCode() * (Int.SIZE_BITS - 1) + point.hashCode()
}

private val curveNearest = perThread { Recent<CurveQuery, Double>(MEETINGS_KEPT) }

private class SplineQuery(val surface: BSplineSurface, val point: Vec3) {
    override fun equals(other: Any?): Boolean = other is SplineQuery && surface === other.surface && point == other.point

    override fun hashCode(): Int = surface.hashCode() * (Int.SIZE_BITS - 1) + point.hashCode()
}

private val splineNearest = perThread { Recent<SplineQuery, FoundNearest>(MEETINGS_KEPT) }

private class LastFound {
    private val kept = arrayOfNulls<FoundNearest>(KEPT)
    private var next = 0

    fun of(p: Vec3): FoundNearest? = kept.firstOrNull { it != null && it.p == p }

    fun keep(found: FoundNearest) {
        kept[next] = found
        next = (next + 1) % KEPT
    }

    private companion object {
        const val KEPT = 4
    }
}

/**
 * How much nearer than each of a surface's spread of [rows] by [columns], at [pointAt], a point of the surface beside it
 * may come: its furthest neighbour either way along u or v, by the square root of two, which is the most [leastBeside]
 * takes off. Each is worked out when first asked.
 */
internal class Beside(private val rows: Int, private val columns: Int, private val pointAt: SpreadPoint) {
    // Laid out as it is made, so a thread that reads it from another sees every number unworked out as such.
    private val known = DoubleArray(rows * columns) { Double.NaN }

    fun reach(i: Int, j: Int): Double {
        val reaches = known
        val at = i * columns + j
        if (!reaches[at].isNaN()) return reaches[at]
        val point = pointAt.at(i, j)
        var furthest = 0.0
        eachAround(i, j, 0 until rows, 0 until columns) { furthest = maxOf(furthest, it.distanceTo(point)) }
        return (furthest * sqrt(2.0)).also { reaches[at] = it }
    }

    /** Each point of the spread either side of the [i]-th along u and the [j]-th along v, within [rows] and [columns]. */
    inline fun eachAround(i: Int, j: Int, rows: IntRange, columns: IntRange, take: (Vec3) -> Unit) {
        if (i - 1 in rows) take(pointAt.at(i - 1, j))
        if (i + 1 in rows) take(pointAt.at(i + 1, j))
        if (j - 1 in columns) take(pointAt.at(i, j - 1))
        if (j + 1 in columns) take(pointAt.at(i, j + 1))
    }

    /** As [eachAround], each with its place in turn round the point ([ON_ALONG_U] and the rest). */
    inline fun eachInTurn(i: Int, j: Int, rows: IntRange, columns: IntRange, take: (Int, Vec3) -> Unit) {
        if (i + 1 in rows) take(ON_ALONG_U, pointAt.at(i + 1, j))
        if (j + 1 in columns) take(ON_ALONG_V, pointAt.at(i, j + 1))
        if (i - 1 in rows) take(BACK_ALONG_U, pointAt.at(i - 1, j))
        if (j - 1 in columns) take(BACK_ALONG_V, pointAt.at(i, j - 1))
    }
}

/**
 * The second derivative at the point [at], each point with its parameter, read from its neighbours either side,
 * [before] and [after]: zero where it lacks one.
 */
private fun bend(before: Pair<Double, Vec3?>, at: Pair<Double, Vec3>, after: Pair<Double, Vec3?>): Vec3 =
    bend(at.first - before.first, after.first - at.first, before.second, at.second, after.second)

/** How far the [k]-th of [samples] lies past the one before it, as [bend] reads it. */
private fun gapBefore(samples: List<Double>, k: Int): Double = samples[k] - samples.getOrElse(k - 1) { 0.0 }

/** How far the one after the [k]-th of [samples] lies past it, as [bend] reads it. */
private fun gapAfter(samples: List<Double>, k: Int): Double = samples.getOrElse(k + 1) { 0.0 } - samples[k]

/** [bend] at [at], [low] in parameter past [lower] and [high] short of [higher]. */
private fun bend(low: Double, high: Double, lower: Vec3?, at: Vec3, higher: Vec3?): Vec3 {
    if (lower == null || higher == null) return Vec3.ZERO
    val both = low + high
    val scale = 2.0 / (low * high * both)
    return Vec3(
        (higher.x * low - at.x * both + lower.x * high) * scale,
        (higher.y * low - at.y * both + lower.y * high) * scale,
        (higher.z * low - at.z * both + lower.z * high) * scale,
    )
}

/**
 * Where the nearest to [p] of a way through [point] at [slope] that turns by [turn] lies along it, from there: Newton's
 * steps on that parabola, none longer than [reach]. A curve's spread is read so, to say where a search from a point of
 * it heads with no evaluation of the curve.
 */
private fun headed(point: Vec3, slope: Vec3, turn: Vec3, p: Vec3, reach: Double): Double {
    // Worked out number by number: asked of every point of the spread near a point sought, its vectors were a tenth of
    // what a collision search left behind it.
    var x = 0.0
    repeat(MODEL_STEPS) {
        val tx = slope.x + turn.x * x
        val ty = slope.y + turn.y * x
        val tz = slope.z + turn.z * x
        val half = x * x / 2.0
        val mx = p.x - (point.x + slope.x * x + turn.x * half)
        val my = p.y - (point.y + slope.y * x + turn.y * half)
        val mz = p.z - (point.z + slope.z * x + turn.z * half)
        val square = tx * tx + ty * ty + tz * tz
        val bent = square - (mx * turn.x + my * turn.y + mz * turn.z)
        val weight = if (bent > 0.0) bent else square
        if (weight > 0.0) x += ((mx * tx + my * ty + mz * tz) / weight).coerceIn(-reach, reach)
    }
    return x
}

/** A point of a curve's spread a search may start from: the least distance beside it, its parameter and where a step heads. */
private class CurveDip(val least: Double, val seed: Double, val heads: Double)

// As many Newton steps as a parabola read from the spread is followed for.
private const val AXES = 3

private const val MODEL_STEPS = 6

// As many steps of the spread as a parabola read from it is trusted over.
private const val MODEL_REACH = 2.0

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
class BSplineCurve(val degree: Int, givenKnots: List<Double>, givenPoints: List<Vec3>, givenWeights: List<Double>? = null) : Curve {
    private val basis = Basis(degree, givenKnots)

    init {
        if (basis.count != givenPoints.size) {
            fail(
                FailureKind.INVALID_INPUT,
                "a B-spline curve of degree $degree with ${givenPoints.size} control points has ${givenPoints.size + degree + 1} knots",
            )
        }
        checkWeights(givenWeights, givenPoints.size)
    }

    /** The first parameter its knots span. */
    val from: Double get() = basis.from

    /** The last parameter its knots span. */
    val to: Double get() = basis.to

    override val period: Double? get() = null

    /**
     * A bound on the curvature over the parameters from [from] to [to]: of the curve cut to that stretch by knots inserted
     * at its ends, from the control points of its weighted points' derivatives, measured from its start. With weights,
     * C' = (G' - (C - c) w') / w and C'' = (G'' - 2 C' w' - (C - c) w'') / w, where G is the weighted points moved by
     * the start c times their weight, each derivative within the hull of its control points and C - c no further than
     * its furthest control point. The speed along the middle's tangent is at least the least reach of G' along it, less
     * that furthest point times the most w' runs, over the most weight. Infinite where a weight is not above zero, where
     * the curve turns a corner wider than the angular tolerance at a knot it repeats, or where that speed is not above zero.
     */
    fun curvatureOver(from: Double, to: Double): Double {
        val (low, high) = maxOf(minOf(from, to), basis.from) to minOf(maxOf(from, to), basis.to)
        val inner = basis.knots.filter { it > low && it < high }
        return when {
            corners(low, high).isNotEmpty() -> Double.POSITIVE_INFINITY
            degree < 2 -> if (inner.isEmpty() && ws == null) 0.0 else Double.POSITIVE_INFINITY
            high <= low -> 0.0
            else -> stretchBound(low, high).takeIf { it.isFinite() } ?: spanCurvature(low, high)
        }
    }

    // Cutting beside a knot can round adjacent controls to one point. The enclosing spans also bound the subarc.
    private fun spanCurvature(low: Double, high: Double): Double {
        val start = basis.knots.last { it <= low }
        val end = basis.knots.first { it >= high }
        return if (low == start && high == end) Double.POSITIVE_INFINITY else stretchBound(start, end)
    }

    /** The knots strictly between [from] and [to] where the curve turns a corner wider than the angular tolerance. */
    fun corners(from: Double, to: Double): List<Double> {
        val k = basis.knots
        return k.filter { it > from && it < to }.distinct().filter { u ->
            k.count { it == u } >= degree &&
                cornerAt(u) > Tolerance.DEFAULT.angular
        }
    }

    /** [curvatureOver] of the stretch from [low] to [high], once its corners are ruled out. */
    private fun stretchBound(low: Double, high: Double): Double {
        val (knots, weighted) = cut(low, high)
        val weights = weighted.map { it.second }
        if (weights.any { it <= 0.0 }) return Double.POSITIVE_INFINITY
        val start = point(low)
        val moved = weighted.map { (p, w) -> p - start * w }
        val furthest = moved.indices.maxOf { (moved[it] / weights[it]).length }
        val first = rates(knots, moved, weights, degree)
        val second = rates(knots.drop(1), first.first, first.second, degree - 1)
        val velocity = derivative((low + high) / 2)
        if (velocity.length == 0.0) return Double.POSITIVE_INFINITY
        val along = velocity.normalized()
        val leastWeight = weights.min()
        val runs = first.second.maxOf { abs(it) }
        val speed = (first.first.minOf { it dot along } - furthest * runs) / weights.max()
        val fastest = (first.first.maxOf { it.length } + furthest * runs) / leastWeight
        val secondRuns = second.second.maxOfOrNull { abs(it) } ?: 0.0
        val bending = (second.first.maxOfOrNull { it.length } ?: 0.0) + 2 * fastest * runs + furthest * secondRuns
        return if (speed <= 0.0) Double.POSITIVE_INFINITY else bending / leastWeight / (speed * speed)
    }

    /**
     * The knots and weighted points, each a point times its weight with the weight, of the curve from [low] to [high]:
     * each end inserted as a knot until it is repeated [degree] times, and the points outside the stretch dropped.
     */
    private fun cut(low: Double, high: Double): Pair<List<Double>, List<Pair<Vec3, Double>>> {
        var knots = basis.knots.toList()
        var weighted = points.indices.map { i -> (ws?.get(i) ?: 1.0).let { w -> points[i] * w to w } }
        listOf(low, high).forEach { u ->
            repeat(degree - knots.count { it == u }) {
                val span = knots.indexOfLast { it <= u }.coerceAtMost(knots.size - degree - 2)
                val before = weighted
                weighted = (0..before.size).map { i ->
                    when {
                        i <= span - degree -> before[i]
                        i > span -> before[i - 1]
                        else -> {
                            val share = (u - knots[i]) / (knots[i + degree] - knots[i])
                            (before[i - 1].first * (1 - share) + before[i].first * share) to
                                (before[i - 1].second * (1 - share) + before[i].second * share)
                        }
                    }
                }
                knots = knots.take(span + 1) + u + knots.drop(span + 1)
            }
        }
        // The stretch's own points: the curve passes through the point before a knot repeated [degree] times, counted
        // from that knot's last copy at the start and its first copy at the end.
        val first = knots.lastIndexOf(low) - degree
        val last = knots.indexOf(high) - 1
        return knots.subList(first, last + degree + 2).toList() to weighted.subList(first, last + 1).toList()
    }

    /** The control points of the derivative of a curve of [order] on [knots] with weighted [points] and [weights]. */
    private fun rates(knots: List<Double>, points: List<Vec3>, weights: List<Double>, order: Int): Pair<List<Vec3>, List<Double>> =
        (0 until points.size - 1).map { i ->
            val run = knots[i + order + 1] - knots[i + 1]
            if (run >
                0.0
            ) {
                (points[i + 1] - points[i]) * (order / run) to (weights[i + 1] - weights[i]) * (order / run)
            } else {
                Vec3.ZERO to 0.0
            }
        }.let { pairs -> pairs.map { it.first } to pairs.map { it.second } }

    /** The angle between its direction just before and just after [u]: nothing where it runs on smoothly there. */
    internal fun cornerAt(u: Double): Double = jet(u, true).first.normalized().let { before ->
        val after = jet(u).first.normalized()
        kotlin.math.atan2((before cross after).length, before dot after)
    }

    private val xs = DoubleArray(givenPoints.size) { givenPoints[it].x }
    private val ys = DoubleArray(givenPoints.size) { givenPoints[it].y }
    private val zs = DoubleArray(givenPoints.size) { givenPoints[it].z }
    private val ws = givenWeights?.toDoubleArray()

    // Its knots, control points and weights are kept once, as the numbers it is evaluated from, and read as lists from
    // them: kept as the lists it was given as well, the RC buggy's curves held each knot boxed and each point twice
    // (2026-12-03).

    /** Its knots, each written as often as it counts. */
    val knots: List<Double> get() = basis.knots.asList()

    /** Its control points. */
    val points: List<Vec3> = object : AbstractList<Vec3>(), RandomAccess {
        override val size: Int get() = xs.size

        override fun get(index: Int): Vec3 = Vec3(xs[index], ys[index], zs[index])
    }

    /** Its weights, one for each control point, where it is rational. */
    val weights: List<Double>? get() = ws?.asList()

    /** This curve with what is given in place of its own. */
    fun copy(
        degree: Int = this.degree,
        knots: List<Double> = this.knots,
        points: List<Vec3> = this.points,
        weights: List<Double>? = this.weights,
    ) = BSplineCurve(degree, knots, points, weights)

    private val hash by lazy { listOf(degree, knots, points, weights).hashCode() }

    override fun equals(other: Any?): Boolean = this === other || (other is BSplineCurve && hash == other.hash && sameAs(other))

    private fun sameAs(other: BSplineCurve): Boolean = degree == other.degree && basis.knots.contentEquals(other.basis.knots) &&
        xs.contentEquals(other.xs) && ys.contentEquals(other.ys) && zs.contentEquals(other.zs) && ws.contentEquals(other.ws)

    override fun hashCode(): Int = hash

    override fun toString(): String = "BSplineCurve(degree=$degree, knots=$knots, points=$points, weights=$weights)"

    private class Jet(val point: Vec3, val first: Vec3, val second: Vec3)

    /** How many times the curve has been evaluated: the work asked of it, the same on every machine. */
    val evaluations: Long get() = evaluated.count

    private val evaluated = WorkCounted()

    /**
     * The sums at [t] of the control points and of their weights, each under the basis functions derived up to
     * [order] times: x, y, z and the weight for each derivative in turn, in the thread's own array, read before the
     * next evaluation ([evaluationScratch]). Every point of the curve comes through here.
     */
    private fun sums(t: Double, order: Int, before: Boolean = false): DoubleArray {
        evaluated.add()
        val functions = (order + 1) * HOMOGENEOUS
        val sums = evaluationScratch(functions + (order + 1) * basis.width)
        val span = basis.fill(t, order, before, sums, functions)
        val weights = ws
        if (weights == null) {
            when (order) {
                0 -> sumUnweighted0(sums, span, functions)
                1 -> sumUnweighted1(sums, span, functions)
                2 -> sumUnweighted2(sums, span, functions)
                else -> sumGeneral(sums, span, order, functions)
            }
            return sums
        }
        sumGeneral(sums, span, order, functions)
        return sums
    }

    private fun sumUnweighted0(sums: DoubleArray, span: Int, functions: Int) {
        val base = span - degree
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var w = 0.0
        for (j in 0..degree) {
            val index = base + j
            val n0 = sums[functions + j]
            x += xs[index] * n0
            y += ys[index] * n0
            z += zs[index] * n0
            w += n0
        }
        sums[0] = x
        sums[1] = y
        sums[2] = z
        sums[WEIGHT] = w
    }

    private fun sumUnweighted1(sums: DoubleArray, span: Int, functions: Int) {
        val base = span - degree
        val wStride = basis.width
        var x0 = 0.0
        var y0 = 0.0
        var z0 = 0.0
        var w0 = 0.0
        var x1 = 0.0
        var y1 = 0.0
        var z1 = 0.0
        var w1 = 0.0
        for (j in 0..degree) {
            val index = base + j
            val px = xs[index]
            val py = ys[index]
            val pz = zs[index]
            val n0 = sums[functions + j]
            val n1 = sums[functions + wStride + j]
            x0 += px * n0
            y0 += py * n0
            z0 += pz * n0
            w0 += n0
            x1 += px * n1
            y1 += py * n1
            z1 += pz * n1
            w1 += n1
        }
        sums[0] = x0
        sums[1] = y0
        sums[2] = z0
        sums[WEIGHT] = w0
        sums[HOMOGENEOUS] = x1
        sums[HOMOGENEOUS + 1] = y1
        sums[HOMOGENEOUS + 2] = z1
        sums[HOMOGENEOUS + WEIGHT] = w1
    }

    private fun sumUnweighted2(sums: DoubleArray, span: Int, functions: Int) {
        val base = span - degree
        val wStride = basis.width
        var x0 = 0.0
        var y0 = 0.0
        var z0 = 0.0
        var w0 = 0.0
        var x1 = 0.0
        var y1 = 0.0
        var z1 = 0.0
        var w1 = 0.0
        var x2 = 0.0
        var y2 = 0.0
        var z2 = 0.0
        var w2 = 0.0
        for (j in 0..degree) {
            val index = base + j
            val px = xs[index]
            val py = ys[index]
            val pz = zs[index]
            val n0 = sums[functions + j]
            val n1 = sums[functions + wStride + j]
            val n2 = sums[functions + 2 * wStride + j]
            x0 += px * n0
            y0 += py * n0
            z0 += pz * n0
            w0 += n0
            x1 += px * n1
            y1 += py * n1
            z1 += pz * n1
            w1 += n1
            x2 += px * n2
            y2 += py * n2
            z2 += pz * n2
            w2 += n2
        }
        sums[0] = x0
        sums[1] = y0
        sums[2] = z0
        sums[WEIGHT] = w0
        sums[HOMOGENEOUS] = x1
        sums[HOMOGENEOUS + 1] = y1
        sums[HOMOGENEOUS + 2] = z1
        sums[HOMOGENEOUS + WEIGHT] = w1
        sums[2 * HOMOGENEOUS] = x2
        sums[2 * HOMOGENEOUS + 1] = y2
        sums[2 * HOMOGENEOUS + 2] = z2
        sums[2 * HOMOGENEOUS + WEIGHT] = w2
    }

    private fun sumGeneral(sums: DoubleArray, span: Int, order: Int, functions: Int) {
        for (d in 0..order) {
            var x = 0.0
            var y = 0.0
            var z = 0.0
            var weight = 0.0
            for (j in 0..degree) {
                val index = span - degree + j
                val w = sums[functions + d * basis.width + j] * (ws?.get(index) ?: 1.0)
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
        val w = sums[WEIGHT]
        val rate = sums[HOMOGENEOUS + WEIGHT]
        val point = Vec3(sums[0] / w, sums[1] / w, sums[2] / w)
        val x = (sums[HOMOGENEOUS] - point.x * rate) / w
        val y = (sums[HOMOGENEOUS + 1] - point.y * rate) / w
        return Moving(t, point, Vec3(x, y, (sums[HOMOGENEOUS + 2] - point.z * rate) / w))
    }

    internal fun secondDerivative(t: Double): Vec3 = jet(t).second

    /**
     * What is read once of the curve for its searches and divisions, each part the first time it is asked for: let go
     * when the document comes to rest but for the parts in use ([AtRest]), and read again, the same, when next asked for.
     * Published whole: a thread that reads it as another reads it anew takes one or the other, never one half made. Kept
     * for good, the reads of the RC buggy's curves held 50 MB at rest (2026-12-01).
     */
    private inner class CurveRead : Forgettable {
        /** The curve at each of its spread of parameters, with its derivative there: one evaluation each, as the point alone. */
        val spread: List<Moving> by lazy { basis.samples.map(::moved) }

        /** [spread]'s points in a tree: the nearest of a thousand found in a few dozen tests. */
        val seedTree: BoxTree by lazy { BoxTree(spread.map { Aabb(it.point, it.point) }) }

        /** How far each of the spread lies from the furthest of its neighbours: a point of the curve between lies within that of one of them. */
        val covers: List<Double> by lazy {
            spread.indices.map { i ->
                listOfNotNull(spread.getOrNull(i - 1), spread.getOrNull(i + 1)).maxOfOrNull { it.point.distanceTo(spread[i].point) } ?: 0.0
            }
        }

        val widestCover: Double by lazy { covers.max() }

        val measured: Measured by lazy(LazyThreadSafetyMode.PUBLICATION) { Measured() }

        override val inUse: Boolean get() = uses > 0 || heldBy?.inUse == true

        override fun forget() {
            if (readNow === this) readNow = null
        }
    }

    /** How many edges of bodies in use hold the curve as given ([AtRest.comeToRest]): counted at rest alone. */
    @Volatile
    internal var uses = 0

    /** The move that made the curve, where it was moved as first read: what is read of it is kept while that is in use. */
    @Volatile
    internal var heldBy: Forgettable? = null

    @Volatile
    private var readNow: CurveRead? = null

    /** What is read once of the curve ([CurveRead]): as read, or read now. */
    private val read: CurveRead get() = readNow ?: CurveRead().also {
        readNow = it
        AtRest.list(it)
    }

    /** What is read of the curve, where it has been read since last let go: what [AtRest] keeps for a part in use. */
    internal val readKept: Forgettable? get() = readNow

    /** The parameter of the seed nearest [p], the first of several as near. */
    private fun nearestSeed(p: Vec3): Double = read.let { r ->
        r.spread[checkNotNull(r.seedTree.nearest(p) { r.spread[it].point.distanceTo(p) })].t
    }

    /**
     * The nearest of a spread of the curve's points, refined within its smooth stretch ([within]), and within the next
     * if a crease is near; where a search ends at a crease, the stretch beyond is searched from there. Where that lies
     * off the curve, the search runs again from each of the spread that may lie nearer ([dips]): a curve that doubles
     * back holds a nearest on each of its turns. The nearest is kept.
     */
    override fun parameter(p: Vec3): Double {
        val cache = curveNearest.get()
        val key = CurveQuery(this, p)
        cache[key]?.let { return it }
        splineNearestSought++
        val start = nearestSeed(p)
        val first = refined(p, start)
        val gap = point(first).distanceTo(p)
        val found = if (gap <= Tolerance.DEFAULT.linear) {
            first
        } else {
            dips(p, gap).fold(listOf(first)) { kept, (seed, heads) ->
                if (kept.any { abs(it - heads) <= maxOf(basis.reach, abs(heads - seed)) * HALF }) kept else kept + refined(p, seed)
            }.minBy { point(it).distanceTo(p) }
        }
        cache[key] = found
        return found
    }

    private fun refined(p: Vec3, start: Double): Double = basis.stretchesNear(start)
        .map { (stretch, from) -> settled(p, stretch, offRest(stretch, p, within(stretch, p, from))) }
        .minBy { point(it).distanceTo(p) }

    /**
     * [t], where a search in [stretch] ended, or where it ended at an end the curve comes to rest at, two of its control
     * points one or nanometres apart, the nearer of it and the end of a search begun a step of the spread in. At rest
     * the curve has no slope to lead a search away, and one begun there stays: a point a twentieth of a millimetre in
     * was found at the end.
     */
    private fun offRest(stretch: Int, p: Vec3, t: Double): Double {
        val start = offRest(
            t,
            basis.from,
            basis.to,
            basis.reach,
            rests,
        ).coerceIn(basis.stretches.start(stretch), basis.stretches.end(stretch))
        if (start == t) return t
        return within(stretch, p, start).takeIf { nearer(point(it).distanceTo(p), point(t).distanceTo(p)) } ?: t
    }

    /** Whether the curve comes to rest at its start, and at its end. */
    private val rests: Pair<Boolean, Boolean> by lazy { restingEnds(points.map { listOf(it) }, Aabb.of(points).size.length) }

    /**
     * The parameters of each of the spread near enough that a point of the curve beside it may lie nearer [p] than [gap]
     * ([leastBeside]), the nearest first, each with where a step from it heads, its bend read from its neighbours: a search
     * from one that heads within half a step of the spread, or half its own step, of a nearest found comes to that one
     * again.
     */
    private fun dips(p: Vec3, gap: Double): List<Pair<Double, Double>> {
        val found = ArrayList<CurveDip>()
        val read = read
        val spread = read.spread
        for (i in read.seedTree.holding(p, gap + read.widestCover)) {
            val point = spread[i].point
            val slope = spread[i].derivative
            val lower = spread.getOrNull(i - 1)
            val higher = spread.getOrNull(i + 1)
            val least = when {
                slope.length > 0.0 && (lower != null || higher != null) ->
                    leastBeside(p, point, lower?.point, higher?.point, slope.normalized())
                else -> p.distanceTo(point) - read.covers[i]
            }
            if (!(least < gap)) continue
            val t = spread[i].t
            val turn = bend(t - (lower?.t ?: 0.0), (higher?.t ?: 0.0) - t, lower?.point, point, higher?.point)
            found.add(CurveDip(least, t, t + headed(point, slope, turn, p, basis.reach)))
        }
        found.sortBy { it.least }
        return found.map { it.seed to it.heads }
    }

    private tailrec fun settled(p: Vec3, stretch: Int, t: Double): Double {
        val next = when {
            t == basis.stretches.start(stretch) && stretch > 0 -> stretch - 1
            t == basis.stretches.end(stretch) && stretch < basis.stretches.lastIndex -> stretch + 1
            else -> return t
        }
        val beyond = within(next, p, t)
        return if (nearer(point(beyond).distanceTo(p), point(t).distanceTo(p))) settled(p, next, beyond) else t
    }

    /**
     * Newton's method on the distance to [p] from [start], kept within one smooth [stretch] and read from its side at its
     * ends, until a step no longer moves it: the next would be that step's square. A step that came out further from
     * [p] than it began is halved instead: far off a tight turn the slope leads past the nearest. Worked number by
     * number, as the curve's [jet] would give it: an edge's parameters are searched for at every point a solid's check
     * and its Booleans ask about, and each step made a dozen vectors and a pair.
     */
    private fun within(stretch: Int, p: Vec3, start: Double): Double {
        val low = basis.stretches.start(stretch)
        val high = basis.stretches.end(stretch)
        val reach = basis.reach
        var t = start
        var from = start
        var gap = Double.POSITIVE_INFINITY
        repeat(NEAREST_STEPS) {
            val sums = sums(t, 2, before = t >= high)
            val w = sums.weight(0)
            val w1 = sums.weight(1)
            val w2 = sums.weight(2)
            val px = sums[0] / w
            val py = sums[1] / w
            val pz = sums[2] / w
            val fx = (sums[HOMOGENEOUS] - px * w1) / w
            val fy = (sums[HOMOGENEOUS + 1] - py * w1) / w
            val fz = (sums[HOMOGENEOUS + 2] - pz * w1) / w
            val sx = (sums[2 * HOMOGENEOUS] - fx * (2.0 * w1) - px * w2) / w
            val sy = (sums[2 * HOMOGENEOUS + 1] - fy * (2.0 * w1) - py * w2) / w
            val sz = (sums[2 * HOMOGENEOUS + 2] - fz * (2.0 * w1) - pz * w2) / w
            val mx = px - p.x
            val my = py - p.y
            val mz = pz - p.z
            val slope = mx * fx + my * fy + mz * fz
            val bend = (fx * fx + fy * fy + fz * fz) + (mx * sx + my * sy + mz * sz)
            val step = when {
                bend > 0.0 -> -slope / bend
                slope > 0.0 -> -reach
                else -> reach
            }
            val aimed = (t + step.coerceIn(-reach, reach)).coerceIn(low, high)
            val here = sqrt(mx * mx + my * my + mz * mz)
            val away = here > gap + NOISE
            val next = if (away) from + (t - from) * HALF else aimed
            val base = if (away) from else t
            if (abs(next - base) <= SETTLED * reach) return next
            if (!away) gap = here
            from = base
            t = next
        }
        return t
    }

    override fun transformed(transform: Transform): BSplineCurve {
        MovedCopies.countNet()
        return BSplineCurve(degree, knots, points.map(transform::point), weights)
    }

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
        // Kept as numbers: a map of boxed rises, its pairs and lists, made 0.75 GB of the RC buggy's collision search.
        val samples = basis.samples
        val rises = Rises(samples, OfNumber { t -> derivative(t) dot axis })
        val heights = points.takeIf { weights == null }?.let { all -> DoubleArray(all.size) { all[it] dot axis } }
        val pieces = basis.pieces
        val trends = DoubleArray(pieces.size) { piece ->
            if (heights ==
                null
            ) {
                Double.NaN
            } else {
                trend(heights, pieces[piece] - degree, pieces[piece])
            }
        }
        val found = ArrayList<Double>()
        for (piece in pieces.indices) {
            val (first, next) = basis.endsOf(piece)
            val trend = trends[piece]
            val after = when {
                !trend.isNaN() && piece == pieces.lastIndex -> 0.0
                !trend.isNaN() && trends[piece + 1].isNaN() -> rises.at(next)
                else -> trends.getOrElse(piece + 1) { 0.0 }
            }
            when {
                trend.isNaN() -> rises.turnsWithin(first, next, from, found)
                trend * after < 0.0 -> found += samples[next]
            }
        }
        return found
    }

    /**
     * The places strictly between [from] and [to] that split the curve into stretches each crossing a plane, of
     * [normal] and signed distance [offset], at most once: the ends of the pieces the plane may cross, and where the
     * curve turns along [normal] within them. A piece lies within the hull of its control points, so one whose control
     * points all keep to one side of the plane has no point on it, and one whose control points go one way along
     * [normal] turns nowhere: neither is evaluated.
     */
    internal fun stopsAcross(normal: Vec3, offset: (Vec3) -> Double, from: Double, to: Double): List<Double> {
        val offsets = DoubleArray(points.size) { offset(points[it]) }
        val samples = basis.samples
        val rises = Rises(samples, OfNumber { t -> derivative(t) dot normal })
        val found = ArrayList<Double>()
        basis.pieces.forEachIndexed { piece, last ->
            if (!reachesAcross(offsets, last - degree, last)) return@forEachIndexed
            val (first, next) = basis.endsOf(piece)
            found += samples[first]
            if (trend(offsets, last - degree, last).isNaN()) {
                SplineWork.piecesSearched++
                rises.turnsWithin(first, next, samples[first], found)
            }
            found += samples[next]
        }
        return found.filter { it > from && it < to }.distinct().sorted()
    }

    /** Whether the [offsets] from [first] up to [last] do not all keep clear of zero on one side of it. */
    private fun reachesAcross(offsets: DoubleArray, first: Int, last: Int): Boolean {
        val clear = Tolerance.DEFAULT.linear
        return (first..last).any { offsets[it] <= clear } && (first..last).any { offsets[it] >= -clear }
    }

    /** The rise along an axis at each of [samples], worked once each when first asked, NaN until then. */
    private class Rises(private val samples: List<Double>, private val rise: OfNumber) {
        private val known = DoubleArray(samples.size) { Double.NaN }

        fun at(sample: Int): Double {
            if (known[sample].isNaN()) known[sample] = rise(samples[sample])
            return known[sample]
        }

        /** Adds to [found] where the rise turns between samples [first] and [next]: at a sample where it is level, past [from]. */
        fun turnsWithin(first: Int, next: Int, from: Double, found: MutableList<Double>) {
            for (sample in first until next) {
                val ra = at(sample)
                val rb = at(sample + 1)
                when {
                    ra == 0.0 -> if (samples[sample] > from) found += samples[sample]
                    (ra < 0.0) != (rb < 0.0) && rb != 0.0 -> found += monotoneRoot(rise, samples[sample], samples[sample + 1], ra, rb)
                }
            }
        }
    }

    /**
     * Which way the steps between [heights] from [first] up to [last] go: 1.0 where every one rises, -1.0 where every
     * one falls, 0.0 where all are level, else NaN.
     */
    private fun trend(heights: DoubleArray, first: Int, last: Int): Double {
        var rising = true
        var falling = true
        var level = true
        for (at in first until last) {
            val step = heights[at + 1] - heights[at]
            rising = rising && step > 0.0
            falling = falling && step < 0.0
            level = level && step == 0.0
        }
        return when {
            rising -> 1.0
            falling -> -1.0
            level -> 0.0
            else -> Double.NaN
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other == this

    /**
     * The curve from [from] up to [to] measured for its chords, once: as many to each smooth stretch between its creases
     * as [perPiece] counts over the stretch's spread of parameters. A crease is always an end of a chord, since a chord
     * across a corner of the curve would cut the corner off.
     */
    internal inner class Chords(private val from: Double, to: Double, private val perPiece: (Double, Double) -> Double) {
        private val asked = Asked(sharedFor(from, to))

        /** Each stretch as its spread of parameters, with what the curve asks for between each and the next. */
        private val stretches: List<Pair<List<Double>, List<Double>>> = basis.creases
            .filter { it > min(from, to) && it < max(from, to) }
            .let { creases -> listOf(from) + (if (from <= to) creases else creases.asReversed()) + to }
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
        needs(cuts(from, to), perPiece, Asked(sharedFor(from, to))).sum()

    /**
     * The curve measured at each of its spread of parameters and between each and the next ([Measured]), for a
     * division from [from] to [to] that runs over at least half the curve: one shorter asks after too little of it.
     */
    private fun sharedFor(from: Double, to: Double): Measured? = if (abs(to - from) * 2.0 >= this.to - this.from) read.measured else null

    /**
     * The curve at each of its spread of parameters, at the middle between each and the next, and arriving at each
     * break where it may crease: what every division of the curve from near one end to the other asks after, measured
     * once for all of them. An edge's curve is divided for the check of each face it bounds and again for its mesh,
     * and each measured it anew. Each is the same to the last bit as measured where it is asked.
     */
    private inner class Measured {
        private val samples = basis.samples
        private val arrivals = basis.breaks.drop(1).filter {
            basis.multiplicity(it) >= degree
        }.associateWith { bent(jet(it, before = true)) }

        // The domain's end is only ever reached from below: where the curve may crease there it is asked after as it arrives.
        private val atSamples = Array(samples.size) { if (it == samples.lastIndex && to in arrivals) null else bent(jet(samples[it])) }
        private val middles = Array(samples.size - 1) { bent(jet((samples[it] + samples[it + 1]) / 2)) }

        /** The curve at [t], where [t] is one of its spread of parameters or the middle between two; null otherwise. */
        fun at(t: Double): Bent? {
            val found = samples.binarySearch(t)
            if (found >= 0) return atSamples[found]
            val below = -found - 2
            return middles.getOrNull(below)?.takeIf { (samples[below] + samples[below + 1]) / 2 == t }
        }

        /** The curve arriving at [t] from below, where [t] is a break it may crease at; null otherwise. */
        fun arriving(t: Double): Bent? = arrivals[t]
    }

    /** The curve's point at a parameter, how fast it moves there and how much it bends there. */
    private class Bent(val point: Vec3, val speed: Double, val bend: Double)

    private fun bent(jet: Jet): Bent = jet.first.length.also { BasisWork.bent++ }.let { speed ->
        Bent(jet.point, speed, if (speed > 0.0) bending(jet.first, jet.second).length else Double.POSITIVE_INFINITY)
    }

    /**
     * The curve at each parameter one division asks after, evaluated the first time: a cut is the end of one piece and
     * the start of the next, and a wide cut's middle is one of the finer cuts. What [shared] measured for every division
     * is taken from it.
     */
    private inner class Asked(private val shared: Measured?) {
        private val known = LinkedHashMap<Double, Bent>()
        private val arriving = LinkedHashMap<Double, Bent>()

        fun at(t: Double): Bent = shared?.at(t) ?: known.getOrPut(t) { bent(jet(t)) }

        /**
         * The curve at [t], an end of a piece that lies [below] it in the parameter or above: at a crease as the piece
         * meets it, not as the curve goes on past. What lies past is the next stretch's, and a writer's hook of a tenth
         * of a micron past the end of an arc bends a million times more than the arc that ends where it starts, whichever
         * way the arc is run.
         */
        fun end(t: Double, below: Boolean): Bent = if (!below || basis.multiplicity(t) < degree) {
            at(t)
        } else {
            shared?.arriving(t) ?: arriving.getOrPut(t) { bent(jet(t, before = true)) }
        }
    }

    /** What [perPiece] counts for the curve between each of [cuts] and the next, from what was [asked] at their ends and middles. */
    private fun needs(cuts: List<Double>, perPiece: (Double, Double) -> Double, asked: Asked): List<Double> = cuts.zipWithNext { a, b ->
        val (start, middle, end) = Triple(asked.end(a, below = b < a), asked.at((a + b) / 2), asked.end(b, below = a < b))
        val chord = start.point.distanceTo(end.point)
        // An end where the curve all but stops, as a cubic whose last two control points are one, bends without bound
        // over a length that shrinks to nothing: its bend there is nothing over nothing. The piece is measured by the
        // circle through its ends and middle instead, which is how far its chord strays from it.
        val reach = abs(b - a)
        val resting = { at: Bent -> !(at.speed * reach > RESTING * chord) }
        val bend = if (resting(start) || resting(end)) {
            maxOf(middle.bend.takeUnless { resting(middle) } ?: 0.0, throughThree(start.point, middle.point, end.point))
        } else {
            maxOf(start.bend, middle.bend, end.bend)
        }
        perPiece(chord, bend)
    }

    /** The bend of the circle through [a], [b] and [c]: twice the sine of the angle at [b] over the chord from [a] to [c]. */
    private fun throughThree(a: Vec3, b: Vec3, c: Vec3): Double {
        val (ab, bc, ca) = Triple(a.distanceTo(b), b.distanceTo(c), c.distanceTo(a))
        val twiceArea = ((b - a) cross (c - a)).length
        val product = ab * bc * ca
        return if (product > 0.0) 2.0 * twiceArea / product else 0.0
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

        /** The share of a step that led away a search takes instead, and of a step it heads within. */
        const val HALF = 0.5

        /** How much further a step may come out, in millimetres, as a point's rounding alone: a step within it has not led away. */
        const val NOISE = 1e-12
    }
}

/** Whether none of a piece's spread beside its [at]-th, [wide] to a row, lies nearer than it, by their [distances]. */
private fun lowest(distances: DoubleArray, wide: Int, at: Int): Boolean {
    for (k in maxOf(at / wide - 1, 0)..minOf(at / wide + 1, distances.size / wide - 1)) {
        for (l in maxOf(at % wide - 1, 0)..minOf(at % wide + 1, wide - 1)) {
            if (distances[k * wide + l] < distances[at]) return false
        }
    }
    return true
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

    /** Its hash, of every knot and point, found once: a surface is a key a body's faces are looked up by, mesh after mesh. */
    private val hash by lazy { listOf(degreeU, degreeV, knotsU, knotsV, net, weights).hashCode() }

    override fun hashCode(): Int = hash

    override fun equals(other: Any?): Boolean = this === other ||
        (
            other is BSplineSurface && hash == other.hash && degreeU == other.degreeU && degreeV == other.degreeV &&
                knotsU == other.knotsU && knotsV == other.knotsV && net == other.net && weights == other.weights
            )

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

    /** The parameters its knots span along u: kept, as every step of every search reads it, and each read made it anew. */
    val spanU: ClosedFloatingPointRange<Double> = basisU.from..basisU.to

    /** The parameters its knots span along v, kept as [spanU] is. */
    val spanV: ClosedFloatingPointRange<Double> = basisV.from..basisV.to

    private val closedU = net.first().indices.all { j ->
        net.first()[j].distanceTo(net.last()[j]) <= Tolerance.DEFAULT.linear && weights?.let { it.first()[j] == it.last()[j] } != false
    }

    override val periodU: Double? get() = if (closedU) basisU.to - basisU.from else null

    /**
     * The line along v the surface closes on itself at, where it closes in u and its knots start there as many times
     * over as its degree and one more: its first row of points is then that line, exactly, over the whole of v. A
     * face's seam edge lies on it; past the edge's ends it runs on as the surface does.
     */
    val seam: BSplineCurve? by lazy {
        BSplineCurve(degreeV, knotsV, net.first(), weights?.first()).takeIf { closedU && knotsU.count { it == knotsU.first() } > degreeU }
    }

    /**
     * The surface at some parameters: its point and its derivatives along u and v there. A spread of a surface keeps one
     * for each of its points, and the parameters, which the spread holds as numbers already, were kept again in each,
     * 225 thousand of them on the RC buggy at rest (2026-11-27).
     */
    internal class Value(val point: Vec3, val du: Vec3, val dv: Vec3)

    /**
     * The point at [u] and [v] and its derivatives along u and v, the rational surface's by the quotient rule, as nine
     * numbers ([Framed]) in this thread's [KeptEvaluation]: read from it when it holds those parameters, else worked out
     * into it. A nearest point once found is asked for its point, its normal and its derivatives in turn.
     */
    private fun evaluate(u: Double, v: Double): DoubleArray {
        kept.held(u, v)?.let { return it }
        val sums = sums(u, v, 1)
        return kept.keeping(u, v).also { sums.framedInto(it) }
    }

    /** The last parameters evaluated on each thread, with what they gave ([evaluate]). */
    private val kept = KeptEvaluations()

    private fun evaluated(uv: Vec2, beforeU: Boolean, beforeV: Boolean): Value {
        val sums = sums(uv.x, uv.y, 1, beforeU, beforeV)
        val w = sums[WEIGHT]
        val point = Vec3(sums[0] / w, sums[1] / w, sums[2] / w)
        return Value(point, sums.slope(ALONG_U, point, w), sums.slope(ALONG_V, point, w))
    }

    /**
     * The derivative whose sums stand at [at], by the quotient rule: those less [point] times the sum of their
     * weights, over the weight [w]. It is worked out number by number: every evaluation ends here, and each vector made
     * on the way was left behind.
     */
    private fun DoubleArray.slope(at: Int, point: Vec3, w: Double): Vec3 = this[at + WEIGHT].let { rate ->
        Vec3((this[at] - point.x * rate) / w, (this[at + 1] - point.y * rate) / w, (this[at + 2] - point.z * rate) / w)
    }

    /**
     * How many times the surface has been evaluated, and the pieces made of it that are asked in its stead: the work
     * asked of it, the same on every machine.
     */
    val evaluations: Long get() = asked.count + made().sumOf { it.evaluations }

    private val asked = WorkCounted()

    /** The surfaces made of this one so far and asked in its stead: the surface parted, or else its smooth pieces. */
    private fun made(): List<BSplineSurface> = when {
        partedOnce.isInitialized() && parted !== this -> listOf(parted)
        piecesOnce.isInitialized() -> smoothPieces.filter { it !== this }
        else -> emptyList()
    }

    private val columns = net.first().size
    private val weighted = WeightedNet(net, weights, degreeU, degreeV)

    /** The net's rows summed along v at the last level asked twice running, kept ([KeptLevel]). */
    private val levels = KeptLevel()

    /**
     * The sums at [atU] and [v] of the control points and of their weights, each under the basis functions derived so many
     * times along u and along v, up to [order] times in all, read by [sum] and [weight]; at a knot, of the piece it
     * starts, or with [beforeU] or [beforeV] of the piece it ends. They stand in the thread's own array, with the
     * functions and the net's rows after them ([WeightedNet.sum]), and are read before the next evaluation
     * ([evaluationScratch]).
     */
    private fun sums(atU: Double, v: Double, order: Int, beforeU: Boolean = false, beforeV: Boolean = false): DoubleArray {
        val u = if (closedU && (atU < basisU.from || atU > basisU.to)) wrapped(atU, basisU.from, basisU.to - basisU.from) else atU
        asked.add()
        val inV = IN_U + (order + 1) * basisU.width
        val rows = inV + (order + 1) * basisV.width
        val rowSums = (degreeU + 1) * (order + 1) * HOMOGENEOUS
        val sums = evaluationScratch(rows + rowSums)
        val pieceU = basisU.fill(u, order, beforeU, sums, IN_U)
        val key = levelKey(pieceU, order, beforeV)
        if (!levels.read(sums, v, key, rows)) {
            val first = (pieceU - degreeU) * columns + basisV.fill(v, order, beforeV, sums, inV) - degreeV
            weighted.rows(sums, first, inV, rows, order)
            levels.summed(sums, v, key, rows, rowSums)
        }
        weighted.across(sums, IN_U, rows, order)
        return sums
    }

    /** How many evaluations have summed the net's rows along v, not read them from a level kept: what a test counts that work by. */
    internal val rowsSummed: Long get() = levels.summed

    private fun DoubleArray.weight(alongU: Int, alongV: Int): Double = this[(alongU * DERIVED + alongV) * HOMOGENEOUS + WEIGHT]

    private fun DoubleArray.sumAt(alongU: Int, alongV: Int, k: Int): Double = this[(alongU * DERIVED + alongV) * HOMOGENEOUS + k]

    /** The point at parameters, its derivatives there and its second derivatives. */
    internal class Curved(val point: Vec3, val du: Vec3, val dv: Vec3, val duu: Vec3, val duv: Vec3, val dvv: Vec3)

    /** The second derivatives by the quotient rule, at a knot as [sums] reads it. */
    internal fun curved(uv: Vec2, beforeU: Boolean = false, beforeV: Boolean = false): Curved =
        curvedOf(DoubleArray(CurvedAt.SIZE).also { curvedInto(uv.x, uv.y, it, beforeU, beforeV) })

    /** As [curved] gives them, number by number [into] the places [CurvedAt] names, each vector's worked as [Vec3]'s operators work it. */
    private fun curvedInto(u: Double, v: Double, into: DoubleArray, beforeU: Boolean = false, beforeV: Boolean = false) {
        val sums = sums(u, v, 2, beforeU, beforeV)
        val w = sums[WEIGHT]
        val wu = sums[ALONG_U + WEIGHT]
        val wv = sums[ALONG_V + WEIGHT]
        val framed = if (!beforeU && !beforeV) kept.keeping(u, v) else null
        for (k in 0 until AXES) {
            val p = sums[k] / w
            val du = (sums[ALONG_U + k] - p * wu) / w
            val dv = (sums[ALONG_V + k] - p * wv) / w
            into[CurvedAt.POINT + k] = p
            into[CurvedAt.ALONG_U + k] = du
            into[CurvedAt.ALONG_V + k] = dv
            if (framed != null) {
                framed[Framed.POINT + k] = p
                framed[Framed.ALONG_U + k] = du
                framed[Framed.ALONG_V + k] = dv
            }
            into[CurvedAt.UU + k] = (sums.sumAt(2, 0, k) - du * (2.0 * wu) - p * sums.weight(2, 0)) / w
            into[CurvedAt.UV + k] = (sums.sumAt(1, 1, k) - du * wv - dv * wu - p * sums.weight(1, 1)) / w
            into[CurvedAt.VV + k] = (sums.sumAt(0, 2, k) - dv * (2.0 * wv) - p * sums.weight(0, 2)) / w
        }
    }

    /** The larger of the two principal curvatures at [uv], whichever way each bends. */
    internal fun curvature(uv: Vec2): Double =
        bendScratch.get().also { curvedInto(uv.x, uv.y, it) }.let { largestCurvature(it, normal(uv)) }

    /**
     * What [runOnPastBorders] last made of this surface, and for how far and to what tolerance: each step of a drag of a
     * face beside it asks again, and a surface made anew has every bend and search worked out again.
     */
    @Volatile
    internal var runOnKnown: Pair<Pair<Double, Tolerance>, BSplineSurface>? = null

    /** The surface this one is run on from ([runOnPastBorders]): the same surface, at the same parameters, over less of them. */
    internal var ranOnFrom: BSplineSurface? = null

    /**
     * The branches this surface was followed along where it meets another, by the two surfaces: two faces that both stay
     * through a move meet where they met, and each trial move of a range would follow them again ([Shells.moveRange]).
     */
    internal val met = MetKept()

    /** How it bends, read once of its shape and shared with every copy of it a thread traces on ([unshared]). */
    internal var shapeRead = ShapeRead()

    /**
     * The accuracy, in millimetres, the file it was read from states its solid to; nothing for one the kernel made. A
     * file's edges lie off the surface by up to that, and a point of one found beside the last along the edge is the
     * same place that near ([dittocad.kernel.topology.parametersFrom]): decision 10.
     */
    var fileAccuracy: Double = 0.0
        internal set

    /** How near a point of a file's edge found beside the last along it is trusted to lie: the file's accuracy, at least the loosest fit. */
    internal val edgeFit: Double get() = maxOf(LOOSEST_FIT, fileAccuracy)

    /** How sharply each open side of the surface bends along itself ([SideBends.read]). */
    internal val sideBends: SideBends
        get() = shapeRead.sideBends ?: SideBends.read(this, basisU.samples, basisV.samples, closedU).also { shapeRead.sideBends = it }

    /** How sharply the surface bends, proven piece by piece of its knot spans, and the points its net closes to ([SurfaceBends.of]). */
    internal val bends: SurfaceBends get() = shapeRead.bends
        ?: (movedFrom?.let { (from, move) -> from.bends.placed(move) } ?: SurfaceBends.of(this))
            .also { shapeRead.bends = it }

    /**
     * The surface this one is a rigid move of, with the move: its bends are read of that one's pieces ([SurfaceBends.placed]),
     * made once for every place a solid is moved to, and for a copy of it placed against it.
     */
    private var movedFrom: Pair<BSplineSurface, Transform>? = null

    /**
     * The gradient of the signed distance at [p]: the normal at the nearest point, and past a border more. Out there the
     * nearest point runs along the border as [p] moves, and the normal it carries turns with it: by that turn, over how
     * far [p] lies out along the surface's slope, the distance changes besides. Given [near], the nearest of a point
     * beside [p], the nearest is searched for from there: the gradient along one sheet of the distance, as its bend is
     * measured about a point ([hessian]), the whole surface never searched again. Given [uv], the nearest's parameters
     * as they were just asked for, it is taken there.
     */
    internal fun distanceGradient(p: Vec3, near: Vec2? = null, uv: Vec2 = near?.let { searchedFrom(p, it) } ?: parameters(p)): Vec3 =
        borderGradient(this, p, uv)

    /** The parameters its columns close over, where every row of the net ends at the point it starts from. */
    override val periodV: Double? by lazy {
        (basisV.to - basisV.from).takeIf { net.all { row -> row.first().distanceTo(row.last()) <= Tolerance.DEFAULT.linear } }
    }

    override fun point(uv: Vec2): Vec3 = evaluate(uv.x, uv.y).vectorAt(Framed.POINT)

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> =
        evaluate(uv.x, uv.y).let { it.vectorAt(Framed.ALONG_U) to it.vectorAt(Framed.ALONG_V) }

    /**
     * As [evaluate] gives them, number by number. An evaluation kept is read; one made here is not kept, and the one
     * kept before it is let go, so what is asked next is evaluated as it would have been; unless told to [keep] it, as
     * [point] keeps it, for a point that is asked about next.
     */
    internal fun framed(u: Double, v: Double, into: DoubleArray, keep: Boolean = false, secondOrder: Boolean = false) {
        if (secondOrder) {
            curvedInto(u, v, into)
            return
        }
        if (keep) {
            evaluate(u, v).copyInto(into, endIndex = Framed.SIZE)
            return
        }
        kept.held(u, v)?.let {
            it.copyInto(into, endIndex = Framed.SIZE)
            return
        }
        kept.forget()
        sums(u, v, 1).framedInto(into)
    }

    /**
     * The ends of v along which the surface is one point whatever its u, as a writer closes a three-sided patch, the
     * corner of a fillet: such a side is no edge of a face, and a face comes to it at a vertex.
     */
    internal val pointSides: List<Closing> by lazy {
        listOf(basisV.from to false, basisV.to to true).mapNotNull { (v, highest) ->
            val along = basisU.samples.map { point(Vec2(it, v)) }
            Closing(v, along.first(), highest).takeIf { along.all { it.distanceTo(along.first()) <= Tolerance.DEFAULT.linear } }
        }
    }

    /**
     * The unit normal, the derivatives crossed. Where a side of the net is one point they cross to nothing: the normal
     * there is the one the surface comes to from inside ([closingNormal]).
     */
    override fun normal(uv: Vec2): Vec3 = evaluate(uv.x, uv.y).unitCross(crossFloor) ?: closingNormal(uv, crossFloor) { curved(it) }

    internal val crossFloor: Double by lazy { crossFloor() }

    /**
     * The surface at its spread of parameters and what is laid out round them ([SpreadShape]), read once of its shape
     * and shared with its copies ([shapeRead]), evaluated on a copy of its own that no search is made on.
     */
    private val spread: SpreadShape
        get() = shapeRead.spread ?: copy().let { clean ->
            SpreadShape(basisU, basisV) { uv -> clean.evaluated(uv, beforeU = false, beforeV = false) }
        }.also { shapeRead.spread = it }

    /** The surface at the [i]-th of its spread of parameters along u and the [j]-th along v, kept once worked out. */
    private fun spreadAt(i: Int, j: Int): Value = spread.valueAt(i, j)

    /**
     * The parameters a search for [p] starts from: the nearest to it of the spread of the surface's points. Only the
     * pieces whose control points come as near as that are evaluated ([pieceTree]): a file's surface has thousands of
     * pieces, and a point near its border is asked after far more often than one of its middle. Its clearance is that of
     * the pieces whose boxes come as near as the nearest ([clearOf]), whichever order they were weighed in.
     */
    private fun nearestSeed(p: Vec3): Seed {
        val across = basisV.pieces.size
        if (basisU.pieces.size == 1 && across == 1) {
            return seedIn(0, 0, p).let { Seed(it.first, maxOf(it.second - coverOf(0, 0), 0.0), 0, 0) }
        }
        var nearest = Double.POSITIVE_INFINITY
        var bestAt = -1
        var bestUv: Vec2? = null
        val weighed = seedsWeighed.get().also { it.clear() }
        val piece = checkNotNull(
            pieceTree.nearestByGap(p) { at, gap ->
                val dist = if (highU && highV) {
                    spread.rows.least(at, p, nearest)
                } else {
                    seedIn(at / across, at % across, p, nearest).also {
                        if (it.second < nearest) {
                            bestAt = at
                            bestUv = it.first
                        }
                    }.second
                }
                weighed.add(at, gap, coverOf(at / across, at % across), dist, nearest)
                nearest = minOf(nearest, dist)
                dist
            },
        )
        val clearance = clearOf(nearest, weighed) { at, ceiling -> seedLeast(at, p, ceiling) }
        val uv = bestUv.takeIf { piece == bestAt } ?: seedIn(piece / across, piece % across, p).first
        return Seed(uv, maxOf(clearance, 0.0), piece / across, piece % across)
    }

    /** Whether a piece of the surface may turn more often between its ends than the spread of a low degree's points sees. */
    private val highDegree = degreeU > SPREAD_OF_LOW_DEGREE || degreeV > SPREAD_OF_LOW_DEGREE

    /** Where a search for a point starts, a distance within which the surface has no point of it, and the piece it is in. */
    private class Seed(val uv: Vec2, val clear: Double, val pieceU: Int, val pieceV: Int)

    /**
     * Besides [seed], the points of the spread of its piece that lie nearer [p] than each of their neighbours, nearest
     * first, at most [OTHER_STARTS]: on a piece of high degree the surface turns several times between the piece's ends,
     * and the nearest of its spread may be on a hill beside the one the point is on.
     */
    private fun otherStarts(p: Vec3, seed: Seed): List<Vec2> {
        if (!highDegree) return emptyList()
        val (rows, columns) = basisU.samplesOf(seed.pieceU) to basisV.samplesOf(seed.pieceV)
        val wide = columns.last - columns.first + 1
        // Each distance is read once into one array: read again for each neighbour of each point, they were lists by the thousand.
        val distances = DoubleArray((rows.last - rows.first + 1) * wide) {
            spreadAt(rows.first + it / wide, columns.first + it % wide).point.distanceTo(p)
        }
        val lows = distances.indices.filter { lowest(distances, wide, it) }.sortedBy { distances[it] }.take(OTHER_STARTS)
        // The seed's neighbours too: a search from the seed held at the piece's side may have stopped short of a nearer point beside
        // it. Along a way the piece is straight its seed lies between two of the spread, on the line between them.
        val row = rows.minBy { abs(basisU.samples[it] - seed.uv.x) } - rows.first
        val column = columns.minBy { abs(basisV.samples[it] - seed.uv.y) } - columns.first
        val beside = (row - 1..row + 1).flatMap { k -> (column - 1..column + 1).map { l -> k to l } }
            .filter { (k, l) -> k * wide in distances.indices && l in 0 until wide && (k != row || l != column) }
            .map { (k, l) -> k * wide + l }
        return (lows + beside)
            .distinct()
            .map { Vec2(basisU.samples[rows.first + it / wide], basisV.samples[columns.first + it % wide]) }
            .filter { it != seed.uv }
    }

    /**
     * How far a point of the [a]-th piece along u and the [b]-th along v may lie from the nearest of the spread of
     * points, or of the lines, its search starts from ([seedIn]): a gap of that spread along u and one along v, where
     * half of each would reach the nearest. It is measured between neighbours of the spread, as [spread] is.
     */
    private fun coverOf(a: Int, b: Int): Double = spread.covers.of(a, b)

    /**
     * The nearest to [p] of the spread of points in the [a]-th piece along u and the [b]-th along v, with how far it is;
     * where none comes within [ceiling], one no nearer than that. A piece straight one way is searched along the lines
     * between its ends that way, which are the surface's own.
     */
    private fun seedIn(a: Int, b: Int, p: Vec3, ceiling: Double = Double.POSITIVE_INFINITY): Pair<Vec2, Double> {
        val sp = spread
        return when {
            basisV.degree == 1 -> basisV.endsOf(b).let { (low, high) ->
                basisU.samplesOf(a).nearestLine(p, { sp.valueAt(it, low).point }) { sp.valueAt(it, high).point }
                    .let { i -> onLine(seed(i, low), seed(i, high), p) }
            }
            basisU.degree == 1 -> basisU.endsOf(a).let { (low, high) ->
                basisV.samplesOf(b).nearestLine(p, { sp.valueAt(low, it).point }) { sp.valueAt(high, it).point }
                    .let { j -> onLine(seed(low, j), seed(high, j), p) }
            }
            else -> sp.rows.nearest(a * basisV.pieces.size + b, p, ceiling)
        }
    }

    /** How far [seedIn] finds the nearest of piece [at], `[a * pieces along v + b]`, lies: most pieces of most surfaces without a pair or point made. */
    private fun seedLeast(at: Int, p: Vec3, ceiling: Double): Double = if (highU &&
        highV
    ) {
        spread.rows.least(at, p, ceiling)
    } else {
        seedIn(at / basisV.pieces.size, at % basisV.pieces.size, p, ceiling).second
    }

    /** Whether the surface bends along u, and along v: a degree past the first. */
    private val highU = degreeU > 1
    private val highV = degreeV > 1

    /** The [i]-th of the spread of parameters along u and the [j]-th along v, with the surface's point there. */
    private fun seed(i: Int, j: Int): Pair<Vec2, Vec3> = Vec2(basisU.samples[i], basisV.samples[j]) to spreadAt(i, j).point

    /** The last points whose parameters were found, with them ([LastFound]). */
    private val last = LastFound()

    /**
     * The parameters of the point nearest [p]: the nearest of a spread of the surface's points, refined within its
     * smooth piece ([within]), and within its neighbours if a crease or the seam of a surface closed in u is near; where
     * a search ends at a crease or the seam, the piece beyond is searched from there. The nearest is kept. A search
     * that ran across a crease would be led by the wrong side's slope.
     */
    override fun parameters(p: Vec3): Vec2 = settledNear?.takeIf { it.first == p }?.second ?: found(p).uv

    /** The last point whose parameters were found beside others known ([parametersNear]), with them: asked for next, not searched for. */
    internal var settledNear: Pair<Vec3, Vec2>? = null

    /**
     * A distance within which no point of the surface lies of [p]: from the control-point hull when that already proves
     * more than [needed], else the spread's proven lower bound ([nearestSeed]) without running Newton refinement or dip
     * searches when that bound already exceeds [needed].
     */
    internal fun clearance(p: Vec3, needed: Double = 0.0): Double {
        cachedFound(p)?.let { return it.clear }
        val boxGap = hullGap(p)
        if (boxGap > needed) return boxGap
        val seed = nearestSeed(p)
        val clear = if (seed.clear > needed) seed.clear else finishNearest(p, seed, null).also(::rememberFound).clear
        return maxOf(boxGap, clear)
    }

    private fun hullGap(p: Vec3): Double {
        if (weights != null && weights.any { row -> row.any { it <= 0.0 } }) return 0.0
        val dx = maxOf(hull.minX - p.x, p.x - hull.maxX, 0.0)
        val dy = maxOf(hull.minY - p.y, p.y - hull.maxY, 0.0)
        val dz = maxOf(hull.minZ - p.z, p.z - hull.maxZ, 0.0)
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun cachedFound(p: Vec3): FoundNearest? = last.of(p) ?: splineNearest.get()[SplineQuery(this, p)]?.also(last::keep)

    private fun found(p: Vec3, hint: Vec2? = null): FoundNearest = cachedFound(p) ?: nearest(p, hint).also(::rememberFound)

    private fun rememberFound(found: FoundNearest) {
        last.keep(found)
        splineNearest.get()[SplineQuery(this, found.p)] = found
    }

    /** How many nearest points have been searched for from the whole spread: the work [parametersNear] spares. */
    internal val searches: Long get() = searched.count

    private val searched = WorkCounted()

    /**
     * The parameters of [p], searched for first from [near], as a point beside it along an edge has them: where that
     * comes to a point of the surface [within] of [p], that is taken, and the spread is not read. When [hint] is true,
     * [near] only hints the starting point of the full search.
     */
    internal fun parametersNear(p: Vec3, near: Vec2, within: Double, kept: Boolean = true, hint: Boolean = false): Vec2 = if (hint) {
        settledNear?.takeIf { it.first == p }?.second ?: found(p, near).uv
    } else {
        searchedFrom(p, near).takeIf { point(it).distanceTo(p) <= within }?.also { if (kept) settledNear = p to it } ?: found(p).uv
    }

    /**
     * The parameters of the nearest point to [p] where the surface comes within [within] of [p], searched from [hint]
     * first; null where no piece of the surface lies that near [p].
     */
    internal fun parametersWithin(p: Vec3, within: Double, hint: Vec2? = null): Vec2? {
        settledNear?.takeIf { it.first == p }?.let { return it.second }
        cachedFound(p)?.let { return it.uv }
        val first = hint?.takeIf { !highDegree }?.let {
            stillWanted()
            searched.add()
            searchedFrom(p, it)
        }
        val gap = first?.let { steppings.settledGap(it.x, it.y) { point(it).distanceTo(p) } } ?: Double.POSITIVE_INFINITY
        return when {
            gap <= Tolerance.DEFAULT.linear -> FoundNearest(p, checkNotNull(first), 0.0).also(last::keep).uv
            gap <= within -> FoundNearest(p, fromDips(p, checkNotNull(first) to gap, emptyList()), 0.0).also(last::keep).uv
            !pieceTree.hasHolding(p, within) -> null
            else -> found(p, hint).uv
        }
    }

    /**
     * The nearest searched for from the nearest of the spread, and where that is further than nothing could lie, from
     * every other of the spread that may lie nearer still ([dips]): a wall that doubles back holds a nearest on each of
     * its turns, and the spread's nearest may stand on the wrong one.
     */
    private fun nearest(p: Vec3, hint: Vec2? = null): FoundNearest {
        stillWanted()
        return finishNearest(p, nearestSeed(p), hint)
    }

    private fun finishNearest(p: Vec3, seed: Seed, hint: Vec2?): FoundNearest {
        searched.add()
        val start = if (hint != null && point(hint).distanceTo(p) <= point(seed.uv).distanceTo(p)) hint else seed.uv
        val first = searchedFrom(p, start)
        val gap = steppings.settledGap(first.x, first.y) { point(first).distanceTo(p) }
        val nearest = if (gap <= seed.clear + Tolerance.DEFAULT.linear) first else fromDips(p, first to gap, others(p, seed, first))
        return FoundNearest(p, nearest, seed.clear)
    }

    /**
     * The nearest to [p] of the [first] found, with its distance, the [others] found, and those searched for from the
     * [dips] nearer than the nearest of them, nearest first: a dip no point beside which may lie nearer than the nearest
     * found yet is not searched from, nor asked where a step from it heads, and nor is any after it. A point beside a
     * thread's flank has a dip on every turn within the first nearest's reach, and modelling each was most of the search.
     */
    private fun fromDips(p: Vec3, first: Pair<Vec2, Double>, others: List<Vec2>): Vec2 {
        val searched = others.mapTo(arrayListOf(first)) { it to point(it).distanceTo(p) }
        var nearest = searched.minOf { it.second }
        val tried = ArrayList<Dip>()
        for (dip in dips(p, nearest).apply { sortWith(BY_LEAST) }) {
            if (dip.least >= nearest) break
            if (!dip.heads || dip.comesToAny(searched, basisU, basisV) || dip.besidesAny(tried, basisU, basisV)) continue
            val found = searchedFrom(p, Vec2(dip.u, dip.v))
            val gap = point(found).distanceTo(p)
            searched += found to gap
            nearest = minOf(nearest, gap)
            tried += dip
        }
        return searched.minBy { it.second }.first
    }

    /**
     * The nearest found from the lowest points of the spread of [seed]'s piece and from the seed's neighbours, on a
     * surface of [highDegree] whose nearest from the seed lies [gap] off: its pieces turn several times between their
     * ends, and a hill between two of their points may hide a nearer point. None where the first cannot be so hidden
     * ([alone]).
     */
    private fun others(p: Vec3, seed: Seed, at: Vec2): List<Vec2> = if (highDegree && !alone(p, at)) {
        otherStarts(p, seed).map {
            othersSearched.add()
            searchedFrom(p, it)
        }
    } else {
        emptyList()
    }

    /** How many searches have started from other points of the spread than its nearest, where a nearest was not alone. */
    internal val otherSearches: Long get() = othersSearched.count

    private val othersSearched = WorkCounted()

    /**
     * The searches to start from the spread, in the pieces whose box comes within [gap] of [p]: one from each of its
     * points beside which a point of the surface may lie nearer [p] than [gap]. A piece straight one way is read along
     * the lines between its ends that way, as [seedIn] reads it, each within its piece's reach ([coverOf]).
     */
    private fun dips(p: Vec3, gap: Double): MutableList<Dip> {
        val found = ArrayList<Dip>()
        for (at in pieceTree.holding(p, gap)) {
            val a = at / basisV.pieces.size
            val b = at % basisV.pieces.size
            when {
                basisV.degree == 1 -> basisV.endsAsRange(b).let { columns ->
                    basisU.endsAsRange(a).mapTo(found) { i -> lineDip(i, columns, p, true, coverOf(a, b)) }
                }
                basisU.degree == 1 -> basisU.endsAsRange(a).let { rows ->
                    basisV.endsAsRange(b).mapTo(found) { j -> lineDip(j, rows, p, false, coverOf(a, b)) }
                }
                // A piece no row of which may be neared by gap is passed over whole, its parts never laid out.
                spread.rows.besidePieceGap(at, p) >= gap -> Unit
                else -> dipsIn(at, p, gap, found)
            }
        }
        found.removeAll { !(it.least < gap) }
        return found.distinctStarts()
    }

    /** Into [found], the [dips] from the spread of piece [at], `[a * pieces along v + b]`. */
    private fun dipsIn(at: Int, p: Vec3, gap: Double, found: MutableList<Dip>) {
        val fans = spread.fans.of(at)
        // A row or a column none of whose points may be neared by gap is passed over whole: each of them is no dip.
        val near = fans.columnsNear(p, gap)
        if (near == 0L) return
        val a = at / basisV.pieces.size
        val b = at % basisV.pieces.size
        for (i in basisU.lowEnd(a)..basisU.highEnd(a)) {
            if (spread.rows.besideGap(at, i, p, fans.reachOfRow(i)) >= gap) continue
            for (j in basisV.lowEnd(b)..basisV.highEnd(b)) if (fans.holds(near, j)) dipAt(i, j, fans, p, gap)?.let(found::add)
        }
    }

    /** How many of the spread searches for a nearest have modelled where a step from each heads: the most a far point asks. */
    internal val modelled: Long get() = headsModelled.count

    private val headsModelled = WorkCounted()

    /**
     * The search to start from the [i]-th of the spread along u and the [j]-th along v, the part of the surface beside
     * which is laid out in [fans]; none where nothing beside it may come nearer [p] than [gap].
     */
    private fun dipAt(i: Int, j: Int, fans: PieceFans, p: Vec3, gap: Double): Dip? {
        val least = fans.least(i, j, p, gap)
        return if (least >= gap) null else SpreadDip(i, j, p, least)
    }

    /** The [Dip] at the [i]-th of the spread along u and the [j]-th along v, for [p]: one object, where it heads modelled by [heads]. */
    private inner class SpreadDip(private val i: Int, private val j: Int, private val p: Vec3, least: Double) :
        Dip(basisU.samples[i], basisV.samples[j], least) {
        override fun model() = heads(i, j, p, this)
    }

    /** Into [dip], where a step from the [i]-th of the spread along u and the [j]-th along v heads for [p]; nowhere past [MODEL_REACH] steps. */
    private fun heads(i: Int, j: Int, p: Vec3, dip: Dip) {
        headsModelled.add()
        val startU = basisU.samples[i]
        val startV = basisV.samples[j]
        val value = spreadAt(i, j)
        val model = models.about(value.point, value.du, value.dv)
        model.bend(true, basisU.samples, i, spreadPointOrNull(i - 1, j), spreadPointOrNull(i + 1, j))
        model.bend(false, basisV.samples, j, spreadPointOrNull(i, j - 1), spreadPointOrNull(i, j + 1))
        model.steps(p, basisU.reach, basisV.reach)
        // A step that heads past an open side stops on it, as the search does: no other of the spread lies out there.
        val toU = (startU + model.stepU).let { if (periodU == null) it.coerceIn(spanU.start, spanU.endInclusive) else it }
        val toV = (startV + model.stepV).let { if (periodV == null) it.coerceIn(spanV.start, spanV.endInclusive) else it }
        if (abs(toU - startU) <= MODEL_REACH * basisU.reach && abs(toV - startV) <= MODEL_REACH * basisV.reach) dip.headsTo(toU, toV)
    }

    /** The point of the spread [k]-th along u and [l]-th along v; none past its ends. */
    private fun spreadPointOrNull(k: Int, l: Int): Vec3? =
        if (k in basisU.samples.indices && l in basisV.samples.indices) spreadAt(k, l).point else null

    /**
     * The search to start from the nearest to [p] of the [at]-th line of the spread across the [ends] of a piece straight
     * that way, along v if [acrossV], whose points lie within [cover] of the lines: it
     * heads along the way the lines are spread by the surface's derivative and bend that way at the line's ends, weighed
     * as the point is between them, its bend read from the lines beside.
     */
    private fun lineDip(at: Int, ends: IntRange, p: Vec3, acrossV: Boolean, cover: Double): Dip {
        val samples = (if (acrossV) basisU else basisV).samples
        val pointAt = { k: Int, end: Int -> samples.getOrNull(k)?.let { (if (acrossV) spreadAt(k, end) else spreadAt(end, k)).point } }
        val jet = { end: Int ->
            val value = if (acrossV) spreadAt(at, end) else spreadAt(end, at)
            val turn = bend(
                samples.getOrElse(at - 1) { 0.0 } to pointAt(at - 1, end),
                samples[at] to value.point,
                samples.getOrElse(at + 1) { 0.0 } to pointAt(at + 1, end),
            )
            (if (acrossV) value.du else value.dv) to turn
        }
        val endOf = { end: Int -> if (acrossV) seed(at, end) else seed(end, at) }
        val (from, to) = endOf(ends.first) to endOf(ends.last)
        val (uv, distance) = onLine(from, to, p)
        return HeadingDip(uv.x, uv.y, distance - cover) {
            val (fromSlope, fromTurn) = jet(ends.first)
            val (toSlope, toTurn) = jet(ends.last)
            val way = to.second - from.second
            val share = (way dot way).let { if (it > 0.0) (((p - from.second) dot way) / it).coerceIn(0.0, 1.0) else 0.0 }
            val (slope, turn) = (fromSlope * (1.0 - share) + toSlope * share) to (fromTurn * (1.0 - share) + toTurn * share)
            val step = headed(from.second + way * share, slope, turn, p, (if (acrossV) basisU else basisV).reach)
            uv + if (acrossV) Vec2(step, 0.0) else Vec2(0.0, step)
        }
    }

    /** Whether [u] lies within a sample's gap of either end of u, where a surface closed in u has its seam. */
    private fun nearSeam(u: Double): Boolean = u - basisU.from <= basisU.reach || basisU.to - u <= basisU.reach

    /**
     * The parameters of the point nearest [p] searched for from [start] within its smooth piece, and within its
     * neighbours if a crease or the seam of a surface closed in u is near.
     */
    private fun searchedFrom(p: Vec3, start: Vec2): Vec2 {
        // A surface smooth throughout, as most of a file's are, has one piece to search: no lists made for it.
        // Across a smooth closed seam, settled() wraps automatically whenever within() reaches the seam; only a creased
        // seam needs an upfront search from the opposite side.
        val creasedSeam = closedU && seamTurns && nearSeam(start.x)
        val alone = searchU.stretches.size == 1 && searchV.stretches.size == 1 && !creasedSeam
        if (alone && basisU.reaches(start.x) && basisV.reaches(start.y)) {
            val u = offRestU(WHOLE, start.x.coerceIn(basisU.from, basisU.to))
            val v = offRestV(WHOLE, start.y.coerceIn(basisV.from, basisV.to))
            return settled(p, WHOLE, within(WHOLE, p, u, v), MAX_HOPS)
        }
        val alongU = searchU.near(start.x) + when {
            !closedU || !seamTurns -> emptyList()
            start.x - basisU.from <= basisU.reach -> listOf(searchU.stretches.lastIndex to basisU.to)
            basisU.to - start.x <= basisU.reach -> listOf(0 to basisU.from)
            else -> emptyList()
        }
        return alongU
            .flatMap { (i, u) -> searchV.near(start.y).map { (j, v) -> Piece(i, j) to Vec2(u, v) } }
            .map { (piece, from) -> settled(p, piece, within(piece, p, offRestU(piece, from.x), offRestV(piece, from.y)), MAX_HOPS) }
            .minBy { point(it).distanceTo(p) }
    }

    /**
     * Where along u a search of [piece] for a nearest starts instead of at [u]: a step of the spread in from a side the surface
     * rests along, as a curve rests at an end ([BSplineCurve.parameter]), its slope across the side nothing; a search
     * begun on such a side has nothing to lead it off. A side closed to a point rests too, and is left the same way.
     */
    private fun offRestU(piece: Piece, u: Double): Double =
        searchU.stretches.held(piece.u, offRest(u, basisU.from, basisU.to, basisU.reach, rests.first))

    /** As [offRestU], along v. */
    private fun offRestV(piece: Piece, v: Double): Double =
        searchV.stretches.held(piece.v, offRest(v, basisV.from, basisV.to, basisV.reach, rests.second))

    /** Whether the surface comes to rest along its sides: where u is least, and most, then where v is. */
    private val rests: Pair<Pair<Boolean, Boolean>, Pair<Boolean, Boolean>> by lazy {
        restingEnds(net, hull.size.length) to restingEnds(net.first().indices.map { j -> net.map { it[j] } }, hull.size.length)
    }

    /** A smooth piece of the surface: a stretch between creases it turns at along u ([searchU]) and one along v. */
    private data class Piece(val u: Int, val v: Int)

    /**
     * The stretches a search for a nearest keeps within along u: between the creases the surface turns at. Where pieces
     * were joined, or a side carried on straight, the knots are written as a crease's are, and the surface passes on
     * smoothly: a search goes on across, as it does within a piece, and is not made again on each side.
     */
    private val searchU by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SearchStretches(basisU, basisU.creases.filter { turnsAt(basisU, it, true) })
    }

    /** As [searchU], along v. */
    private val searchV by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SearchStretches(basisV, basisV.creases.filter { turnsAt(basisV, it, false) })
    }

    private tailrec fun settled(p: Vec3, piece: Piece, uv: Vec2, hops: Int): Vec2 {
        val beside = neighbours(piece, uv).takeIf { hops > 0 }.orEmpty()
        if (beside.isEmpty()) return uv
        val gap = point(uv).distanceTo(p)
        val beyond = beside.map { (next, from) -> next to within(next, p, from.x, from.y) }
            .minByOrNull { point(it.second).distanceTo(p) }
            ?.takeIf { nearer(point(it.second).distanceTo(p), gap) }
            ?: return uv
        return settled(p, beyond.first, beyond.second, hops - 1)
    }

    /** The pieces that share the side of [piece] that [uv] lies on, each with the parameters of the same point in it. */
    private fun neighbours(piece: Piece, uv: Vec2): List<Pair<Piece, Vec2>> {
        val alongU = searchU.stretches
        val alongV = searchV.stretches
        val lastU = alongU.lastIndex
        val acrossU = when {
            uv.x == alongU.start(piece.u) && piece.u > 0 -> piece.copy(u = piece.u - 1) to uv
            uv.x == alongU.start(piece.u) && closedU -> piece.copy(u = lastU) to Vec2(basisU.to, uv.y)
            uv.x == alongU.end(piece.u) && piece.u < lastU -> piece.copy(u = piece.u + 1) to uv
            uv.x == alongU.end(piece.u) && closedU -> piece.copy(u = 0) to Vec2(basisU.from, uv.y)
            else -> null
        }
        val acrossV = when {
            uv.y == alongV.start(piece.v) && piece.v > 0 -> piece.copy(v = piece.v - 1) to uv
            uv.y == alongV.end(piece.v) && piece.v < alongV.lastIndex -> piece.copy(v = piece.v + 1) to uv
            else -> null
        }
        // Most searches end inside their piece, with no side to cross: no list made for them.
        return if (acrossU == null && acrossV == null) emptyList() else listOfNotNull(acrossU, acrossV)
    }

    /**
     * The parameters of the point of [piece] nearest [p], found from [u] and [v] by steps none longer than the spread between
     * the surface's samples, kept within the piece and read from its side at its ends, until a step no longer moves
     * them. A step takes the surface as flat (Gauss–Newton): towards a point on the surface each closes a greater share
     * than the last, towards one off a surface that bends the same share every time, the bend times the distance. Once
     * the share is no longer falling ([STEADY]) the steps after count the bend (Newton). A step that came out further
     * from [p] than it began is halved instead: far off a surface that bends tighter than its distance, the slopes lead
     * past the nearest, and a search led on by them never settles; across a wide piece of high degree the surface
     * taken as flat overshoots, and steps that each overshot ran the search away to a corner of the patch.
     */
    private fun within(piece: Piece, p: Vec3, u: Double, v: Double): Vec2 {
        val at = steppings.from(u, v, basisU.reach, basisV.reach)
        val settled = at.settled { bent -> stepped(piece, p, bent, at) }
        // Where the search last stood is most often where it ends, and is asked for next, its point and its normal: kept
        // as an evaluation is ([evaluate]), read from the sums that still stand.
        at.kept?.framedInto(kept.keeping(at.stoodU, at.stoodV))
        if (settled) at.settledAt()
        return Vec2(at.u, at.v)
    }

    /**
     * Each thread's search state, begun afresh for each search, and the parameters the last search settled at, with how
     * far from its point they lie: those of the step before, which moved them by too little to tell.
     */
    private val steppings = Steppings()
    private val models = Models()

    /**
     * The step from where [at] stands, left there, with how far that lay from [p]. A step held at a side of the piece
     * takes the other parameter's best beside it: where the surface's lines are not square to each other, the step free
     * of the side would stop short along the side.
     */
    private fun stepped(piece: Piece, p: Vec3, bent: Boolean, at: Stepping) {
        val alongU = searchU.stretches
        val alongV = searchV.stretches
        val order = if (bent) 2 else 1
        val endU = at.u >= alongU.end(piece.u)
        val endV = at.v >= alongV.end(piece.v)
        val read = sums(at.u, at.v, order, endU, endV).also { at.take(p, it, bent) }
        val beforeU = basisU.readsBefore(at.u, at.freeU, endU, alongU, piece.u)
        val beforeV = basisV.readsBefore(at.v, at.freeV, endV, alongV, piece.v)
        val again = beforeU != endU || beforeV != endV
        val sums = if (again) sums(at.u, at.v, order, beforeU, beforeV).also { at.take(p, it, bent) } else read
        at.kept = sums.takeIf { !beforeU && !beforeV }
        at.step(alongU.start(piece.u), alongU.heldAt(piece.u, at.u, beforeU), alongV.start(piece.v), alongV.heldAt(piece.v, at.v, beforeV))
    }

    // A point that is nowhere, as a search that ran away gives, is no distance from the surface, as from any other kind.
    override fun signedDistance(p: Vec3): Double = if (p.isFinite) parameters(p).let { (p - point(it)) dot normal(it) } else Double.NaN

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
        MovedCopies.countNet()
        val moved = net.map { it.map(transform::point) }
        return if (transform.reflects) {
            BSplineSurface(degreeU, degreeV, basisU.reversedKnots(), knotsV, moved.reversed(), weights?.reversed())
        } else {
            copy(net = moved).also {
                it.movedFrom =
                    movedFrom?.let { (from, before) -> from to (transform after before) } ?: (this to transform)
            }
        }.also { it.fileAccuracy = fileAccuracy }
    }

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean =
        other == this || (other is BSplineSurface && (runsOn(other) || other.runsOn(this) || sameSweep(this, other, tolerance)))

    /**
     * Each pair of neighbours of a spread of the surface's points, those along u and those along v: how far apart they
     * lie, and how far their normals. Along a way its pieces are straight the spread is their ends alone.
     */
    private val turns: Pair<Gaps, Gaps> get() = shapeRead.turns ?: turnsOf().also { shapeRead.turns = it }

    private fun turnsOf(): Pair<Gaps, Gaps> {
        val (us, vs) = basisU.stations to basisV.stations
        val values = us.map { i -> vs.map { j -> spreadAt(i, j) } }
        // Where the derivatives cross to nothing, at a side closed to a point, the normal is asked for as ever.
        val normals = values.mapIndexed { i, row ->
            row.mapIndexed { j, at -> (at.du cross at.dv).takeIf { it.length > 0.0 }?.normalized() ?: normal(seed(us[i], vs[j]).first) }
        }
        val apart = { i: Int, j: Int, k: Int, l: Int -> values[i][j].point.distanceTo(values[k][l].point) }
        val turned = { i: Int, j: Int, k: Int, l: Int -> normals[i][j].distanceTo(normals[k][l]) }
        return Gaps(us.size - 1, vs.size) { far, i, j -> if (far) apart(i, j, i + 1, j) else turned(i, j, i + 1, j) } to
            Gaps(vs.size - 1, us.size) { far, j, i -> if (far) apart(i, j, i, j + 1) else turned(i, j, i, j + 1) }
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
     * The surface gap by gap of its spread along u, or [alongU] false along v: a surface a file fitted bends sharply in
     * one place and hardly in the next. With [along] only the gaps that reach it are given, and with [across] each is
     * measured between the points whose other parameter lies in it or next beyond it: a face that is a small part of its
     * surface is drawn by its own part's bend.
     */
    internal fun strides(
        alongU: Boolean,
        least: Double,
        along: ClosedFloatingPointRange<Double>? = null,
        across: ClosedFloatingPointRange<Double>? = null,
    ): List<Stride> = if (alongU) {
        strides(basisU to along, basisV to across, turns.first, least)
    } else {
        strides(basisV to along, basisU to across, turns.second, least)
    }

    /**
     * The surface as its smooth pieces, one for each stretch between creases along u and along v, each a surface of
     * its own over the same points: itself where it has no crease.
     */
    internal val smoothPieces: List<BSplineSurface> get() = piecesOnce.value

    private val piecesOnce: Lazy<List<BSplineSurface>> = lazy {
        val (alongU, alongV) = basisU.slices(turnsAlongU()) to basisV.slices(transposed().turnsAlongU())
        when {
            parted !== this -> parted.smoothPieces
            alongU.size == 1 && alongV.size == 1 -> listOf(this)
            else -> slicedIntoPieces(alongU, alongV)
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
            (listOf(0).filter { closedU && turnsAlongU().isNotEmpty() } + basisU.slices(turnsAlongU()).drop(1).map { it.second })
                .map { row -> BSplineCurve(degreeV, knotsV, net[row], weights?.get(row)) } +
                basisV.slices(transposed().turnsAlongU()).drop(1).map { (_, column) ->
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
            smoothPieces.any { it.knotsU.first() != basisU.from && abs(it.knotsU.first() - u) <= AT_KNOT * (basisU.to - basisU.from) } ||
            smoothPieces.any { it.knotsV.first() != basisV.from && abs(it.knotsV.first() - uv.y) <= AT_KNOT * (basisV.to - basisV.from) }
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
            (basisU.multiplicity(at) until degreeU).fold(this) { surface, _ -> surface.withKnotAlongU(at, surface.basisU.inserting(at)) }
        }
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
        Aabb.of(points)
    }

    /** A box the whole surface lies in: that of its control points, their weights positive. */
    internal val hull: Aabb by lazy { Aabb.of(net.flatten()) }

    /**
     * The surface's pieces each in a box, in a tree: a piece lies within the hull of the control points that draw it,
     * their weights positive, so what passes none of the boxes passes clear of the surface.
     */
    internal val pieceTree: BoxTree
        get() = shapeRead.pieceTree ?: BoxTree(
            basisU.pieces.flatMap { i ->
                basisV.pieces.map { j ->
                    val points = (i - degreeU..i).flatMap { net[it].subList(j - degreeV, j + 1) }
                    Aabb.of(points)
                }
            },
        ).also { shapeRead.pieceTree = it }

    /**
     * The pieces the segment from [origin] along unit [direction] for [length] may come within [margin] of, each by
     * the least and most of its parameters: none proves it comes that near no part of the surface, with no search of it.
     */
    internal fun piecesMet(origin: Vec3, direction: Vec3, length: Double, margin: Double): List<Pair<Vec2, Vec2>> =
        pieceTree.meeting(origin, direction, length, margin).map(::pieceAt)

    @Volatile
    private var movedSpreadKept: MovedSpread? = null

    /** The surface's spread of points moved along its normal, as an offset's are, searched through [pieceTree] ([MovedSpread]). */
    internal val movedSpread: MovedSpread
        get() = movedSpreadKept ?: MovedSpread(pieceTree, basisU, basisV, ::spreadAt).also { movedSpreadKept = it }

    private fun pieceAt(at: Int): Pair<Vec2, Vec2> {
        val (i, j) = basisU.pieces[at / basisV.pieces.size] to basisV.pieces[at % basisV.pieces.size]
        return Vec2(knotsU[i], knotsV[j]) to Vec2(knotsU[i + 1], knotsV[j + 1])
    }

    private companion object {
        /** Where in [sums] the functions along u start: after the sums themselves. */
        const val IN_U = DERIVED * DERIVED * HOMOGENEOUS

        /** As many pieces as a search may go on into: more than any point's nearest lies beyond. */
        const val MAX_HOPS = 8

        /** The one piece of a surface smooth throughout. */
        val WHOLE = Piece(0, 0)

        /** The highest degree whose pieces' spread of points leaves no hill between them, and needs one start alone. */
        const val SPREAD_OF_LOW_DEGREE = 4

        /** How many of its spread's lowest points a search on a piece of higher degree starts from, besides the seed's neighbours. */
        const val OTHER_STARTS = 4

        /** How near a knot a parameter is on it, as a share of the knots' span. */
        const val AT_KNOT = 1e-9
    }
}

/** A 2 × 2 matrix by its rows, `a b` over `c d`: steps along a surface in parts of its two derivatives. */
internal class Matrix2(val a: Double, val b: Double, val c: Double, val d: Double) {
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

/**
 * The first of these lines of the spread, each [from] one point [to] another, that none lies nearer [p] than, as
 * [onLine] measures it: measured number by number, every search for a point's parameters on a ruled surface reads them.
 */
private inline fun IntRange.nearestLine(p: Vec3, from: (Int) -> Vec3, to: (Int) -> Vec3): Int {
    var nearest = first
    var leastSq = Double.POSITIVE_INFINITY
    for (k in this) {
        val start = from(k)
        val end = to(k)
        val x = end.x - start.x
        val y = end.y - start.y
        val z = end.z - start.z
        val squared = x * x + y * y + z * z
        val ahead = (p.x - start.x) * x + (p.y - start.y) * y + (p.z - start.z) * z
        val along = if (squared > 0.0) (ahead / squared).coerceIn(0.0, 1.0) else 0.0
        val gapX = start.x + x * along - p.x
        val gapY = start.y + y * along - p.y
        val gapZ = start.z + z * along - p.z
        val distSq = gapX * gapX + gapY * gapY + gapZ * gapZ
        if (distSq < leastSq) {
            leastSq = distSq
            nearest = k
        }
    }
    return nearest
}

/** The most steps a search of a surface for a nearest point takes. */
private const val SURFACE_STEPS = 24

/** A step this small a share of the spread between samples has settled: the next would be its square. */
private const val SETTLED = 1e-12

/** A step's share of the one before is no longer falling when it is this much of the last share or more. */
private const val STEADY = 0.5

/** The share of a step that led away a search takes instead, and of a step it heads within. */
private const val HALF = 0.5

/** How much further a step may come out, in millimetres, as a point's rounding alone: a step within it has not led away. */
private const val NOISE = 1e-12

/** How many numbers a surface's evaluation sums for each derivative, its weight the last of them. */
private const val HOMOGENEOUS = 4
private const val WEIGHT = 3

/** As many derivatives along each parameter as a surface's evaluation has places for, the value itself among them. */
private const val DERIVED = 3

/** Where in a surface's evaluation the sums under the functions derived once along u stand, and once along v. */
private const val ALONG_U = DERIVED * HOMOGENEOUS
private const val ALONG_V = HOMOGENEOUS

/** The [k]-th of a point's three numbers. */
private fun Vec3.along(k: Int): Double = when (k) {
    0 -> x
    1 -> y
    else -> z
}

/**
 * The model of a surface about [point]: its slopes [du] and [dv] there, and its bends along u and along v read from the
 * spread ([bend]), none till read; where its [steps] last headed is [stepU] and [stepV]. One is kept for each thread
 * ([Models]) and set [about] each point: a far point models thousands of these a search, and each was six objects.
 */
private class Model(val owner: Any) {
    var point: Vec3 = Vec3.ZERO
        private set
    var du: Vec3 = Vec3.ZERO
        private set
    var dv: Vec3 = Vec3.ZERO
        private set

    // The bend along u, then along v, a coordinate each.
    private val bends = DoubleArray(2 * AXES)
    var stepU = 0.0
        private set
    var stepV = 0.0
        private set

    /** The model about [point], its slopes [du] and [dv], unbent and not yet stepped. */
    fun about(point: Vec3, du: Vec3, dv: Vec3): Model = apply {
        this.point = point
        this.du = du
        this.dv = dv
        bends.fill(0.0)
        stepU = 0.0
        stepV = 0.0
    }

    /**
     * Its bend along u if [alongU], else along v, at the [k]-th of [samples] that way, read from [lower] and [higher] at
     * those either side; none without both.
     */
    fun bend(alongU: Boolean, samples: List<Double>, k: Int, lower: Vec3?, higher: Vec3?) {
        if (lower == null || higher == null) return
        val low = gapBefore(samples, k)
        val high = gapAfter(samples, k)
        val both = low + high
        val scale = 2.0 / (low * high * both)
        val first = if (alongU) 0 else AXES
        for (k in 0 until AXES) bends[first + k] = (higher.along(k) * low - point.along(k) * both + lower.along(k) * high) * scale
    }

    /**
     * Where Newton's steps towards [p] on the model head in [MODEL_STEPS] steps, each no longer than [reachU] along u
     * and [reachV] along v: the least squares of each step on the flat model, with its bend added where the sum still
     * has a least value, worked out in numbers alone. A search for a nearest point models hundreds of thousands of these
     * a second, and making a matrix, a step and a point for each was most of the collision search's garbage.
     */
    fun steps(p: Vec3, reachU: Double, reachV: Double) {
        val uux = bends[0]
        val uuy = bends[1]
        val uuz = bends[2]
        val vvx = bends[AXES]
        val vvy = bends[AXES + 1]
        val vvz = bends[AXES + 2]
        var xu = 0.0
        var xv = 0.0
        repeat(MODEL_STEPS) {
            // The slopes where the model stands: du + duu xu, dv + dvv xv.
            val ux = du.x + uux * xu
            val uy = du.y + uuy * xu
            val uz = du.z + uuz * xu
            val vx = dv.x + vvx * xv
            val vy = dv.y + vvy * xv
            val vz = dv.z + vvz * xv
            // What the model's point misses p by: p - (point + du xu + dv xv + duu xu² / 2 + dvv xv² / 2).
            val hu = xu * xu / 2.0
            val hv = xv * xv / 2.0
            val mx = p.x - ((((point.x + du.x * xu) + dv.x * xv) + uux * hu) + vvx * hv)
            val my = p.y - ((((point.y + du.y * xu) + dv.y * xv) + uuy * hu) + vvy * hv)
            val mz = p.z - ((((point.z + du.z * xu) + dv.z * xv) + uuz * hu) + vvz * hv)
            // The flat least squares, with the bend added where the sum still has a least value.
            val fa = ux * ux + uy * uy + uz * uz
            val fb = ux * vx + uy * vy + uz * vz
            val fd = vx * vx + vy * vy + vz * vz
            val ta = fa + -(mx * uux + my * uuy + mz * uuz)
            val tb = fb + 0.0
            val td = fd + -(mx * vvx + my * vvy + mz * vvz)
            val bent = ta > 0.0 && ta * td - tb * tb > 0.0
            val a = if (bent) ta else fa
            val b = if (bent) tb else fb
            val d = if (bent) td else fd
            val r = mx * ux + my * uy + mz * uz
            val s = mx * vx + my * vy + mz * vz
            val determinant = a * d - b * b
            val su = when {
                determinant > 0.0 -> (d * r - b * s) / determinant
                a > 0.0 -> (r - b * 0.0) / a
                else -> 0.0
            }
            val sv = when {
                determinant > 0.0 -> (a * s - b * r) / determinant
                d > 0.0 -> (s - b * 0.0) / d
                else -> 0.0
            }
            xu += su.coerceIn(-reachU, reachU)
            xv += sv.coerceIn(-reachV, reachV)
        }
        stepU = xu
        stepV = xv
    }
}

/** Whether [t] lies in a basis's domain or within a sample's gap of it. */
private fun Basis.reaches(t: Double): Boolean = t >= from - reach && t <= to + reach

/**
 * Whether the surface turns at the crease [t] of [basis], along u ([alongU]) or v: across it any line of the net turns further
 * than [SEAM_TURN] at the point the surface passes through, the slopes each side of it lying along the legs, or a
 * leg is nothing; or the pieces need not meet there at all.
 */
private fun BSplineSurface.turnsAt(basis: Basis, t: Double, alongU: Boolean): Boolean {
    if (basis.multiplicity(t) > basis.degree) return true
    val k = (if (alongU) knotsU else knotsV).indexOfLast { it == t } - basis.degree
    val lines = if (alongU) {
        net.first().indices.map { j -> Triple(net[k - 1][j], net[k][j], net[k + 1][j]) }
    } else {
        net.map { row -> Triple(row[k - 1], row[k], row[k + 1]) }
    }
    return lines.any { (before, at, after) ->
        val (into, out) = (at - before) to (after - at)
        val size = into.length * out.length
        size == 0.0 || (into dot out) <= 0.0 || (into cross out).length > SEAM_TURN * size
    }
}

/**
 * The sine of the most a surface may turn at a crease that a search goes on across: one from a point off it by d
 * that ends past such a turn of θ instead of at it lies off the nearest by d θ² / 2 at most, below the linear
 * tolerance within a model's reach. Pieces a file wrote to meet smoothly turn by millionths.
 */
private const val SEAM_TURN = 1e-4

/**
 * Whether the points at [a] and [b] lie as near along the surface as through space: the difference of their
 * parameters, carried by the slopes at either, reaches no more than [JOINED] times as far as the points lie apart.
 * Where it reaches further the surface comes round near itself, as a thread's turns do, and they lie on parts of it
 * with a gap between.
 */
internal fun BSplineSurface.joined(a: Vec2, b: Vec2): Boolean {
    val across = Vec2(shortWay(b.x - a.x, periodU), shortWay(b.y - a.y, periodV))
    val along = listOf(a, b).minOf { derivatives(it).let { (du, dv) -> (du * across.x + dv * across.y).length } }
    return along <= JOINED * point(a).distanceTo(point(b))
}

/** The [difference] of two parameters, the short way round where they close over a [period]. */
private fun shortWay(difference: Double, period: Double?): Double = period?.let { difference - it * round(difference / it) } ?: difference

/** Nearest points this many times further apart along the surface than through space lie on parts of it apart. */
private const val JOINED = 2.0

/**
 * The [gaps] along [own] basis, each a pair for every station of the [other], as strides: of the gaps that reach
 * the own range, or all where none does, measured at the other's stations in or next beyond its range.
 */
private fun strides(
    own: Pair<Basis, ClosedFloatingPointRange<Double>?>,
    other: Pair<Basis, ClosedFloatingPointRange<Double>?>,
    gaps: Gaps,
    least: Double,
): List<BSplineSurface.Stride> {
    val samples = own.first.stations.map(own.first.samples::get)
    val beside = other.first.stations.map(other.first.samples::get).let { at ->
        val range = other.second ?: return@let at.indices.toList()
        at.indices.filter {
            at[minOf(it + 1, at.lastIndex)] >= range.start && at[maxOf(it - 1, 0)] <= range.endInclusive
        }.ifEmpty { at.indices.toList() }
    }
    val reached = own.second?.let { range ->
        (0 until gaps.count).filter { samples[it + 1] >= range.start && samples[it] <= range.endInclusive }
    }
    return (reached?.ifEmpty { null } ?: (0 until gaps.count)).map { at ->
        val bend = beside.filter { gaps.apart(at, it) > least }.maxOfOrNull { gaps.turned(at, it) / gaps.apart(at, it) } ?: 0.0
        BSplineSurface.Stride(samples[at], samples[at + 1], beside.maxOf { gaps.apart(at, it) }, bend)
    }
}

/**
 * The [count] gaps of a surface's spread along one way, each measured at [width] stations of the other: how far apart
 * the two points lie and how far their normals, kept as plain numbers, as [measure] gives them for the gap, the station
 * and whether the distance apart (true) or the turn is asked for.
 */
internal class Gaps(val count: Int, private val width: Int, measure: (Boolean, Int, Int) -> Double) {
    private val apart = DoubleArray(count * width) { measure(true, it / width, it % width) }
    private val turned = DoubleArray(count * width) { measure(false, it / width, it % width) }

    fun apart(gap: Int, station: Int): Double = apart[gap * width + station]

    fun turned(gap: Int, station: Int): Double = turned[gap * width + station]
}

/** The [stretches] of [basis] between [creases], where a search for a nearest keeps within each. */
private class SearchStretches(basis: Basis, creases: List<Double>) {
    val stretches = Stretches(listOf(basis.from) + creases + basis.to)
    private val reach = basis.reach

    /** As [Basis.stretchesNear] gives them, between these creases. */
    fun near(t: Double): List<Pair<Int, Double>> = stretches.near(t, reach)
}

/**
 * A search for a surface's nearest point as it stands: the parameters [u] and [v] it has reached, and once [take]n there,
 * how far they lay from the point ([gap]) and the least squares of the step on, number by number.
 */
private class Stepping(var u: Double, var v: Double, private var reachU: Double, private var reachV: Double) {
    /** The thread this search state is kept for ([Steppings]). */
    var owner: Any? = null

    /** Where the last search on it that settled ended, with [fromGap] then: kept across searches begun afresh. */
    var settledU = Double.NaN
    var settledV = Double.NaN
    var settledGap = Double.NaN
    var anySettled = false

    /** Sets the search to begin afresh at [u] and [v], as one made new there would. */
    fun from(u: Double, v: Double, reachU: Double, reachV: Double): Stepping = apply {
        this.u = u
        this.v = v
        this.reachU = reachU
        this.reachV = reachV
        gap = 0.0
        kept = null
        stoodU = u
        stoodV = v
        fromGap = Double.POSITIVE_INFINITY
        a = 0.0
        b = 0.0
        d = 0.0
        r = 0.0
        s = 0.0
    }

    /** Keeps where the search ends as where the last one settled. */
    fun settledAt() {
        settledU = u
        settledV = v
        settledGap = fromGap
        anySettled = true
    }

    var gap = 0.0
        private set

    /** The sums the search last read, where they are those an evaluation of the same parameters would leave. */
    var kept: DoubleArray? = null

    /** Where the search stood when it last read the surface. */
    var stoodU = u
    var stoodV = v

    /** How far from the point the last step that led no further away began. */
    var fromGap = Double.POSITIVE_INFINITY

    /**
     * Steps taken, each by [step] from where the search stands, told whether it counts the surface's bend, until one
     * no longer moves the parameters, as shares of [reachU] and [reachV], or the steps run out: whether it settled.
     * Worked number by number in one place: a search made a dozen objects a step, and a face's move range searched
     * millions of times (gigabytes for one pick on a file's solid).
     */
    inline fun settled(step: (Boolean) -> Unit): Boolean {
        var fromU = u
        var fromV = v
        var moved = 0.0
        var rate = Double.POSITIVE_INFINITY
        var bent = false
        var left = SURFACE_STEPS
        do {
            stoodU = u
            stoodV = v
            step(bent)
            val away = gap > fromGap + NOISE
            if (away) {
                u = fromU + (stoodU - fromU) * HALF
                v = fromV + (stoodV - fromV) * HALF
            } else {
                fromU = stoodU
                fromV = stoodV
                fromGap = gap
            }
            val stepped = maxOf(abs(u - fromU) / reachU, abs(v - fromV) / reachV)
            val stepRate = if (away) rate else stepped / moved
            bent = bent || away || (stepped < 1.0 && stepRate > STEADY * rate)
            moved = stepped
            rate = stepRate
            left--
        } while (moved > SETTLED && left > 0)
        return moved <= SETTLED
    }
    private var a = 0.0
    private var b = 0.0
    private var d = 0.0
    private var r = 0.0
    private var s = 0.0

    /**
     * The surface at [u] and [v] as its evaluation left it in [sums], derived once, or with [bent] twice: where it stands,
     * its slopes and where a step counts them its bends, read number by number as the surface's own evaluations read them.
     */
    fun take(p: Vec3, sums: DoubleArray, bent: Boolean) {
        val w = sums[WEIGHT]
        val rateU = sums[ALONG_U + WEIGHT]
        val rateV = sums[ALONG_V + WEIGHT]
        var flatA = 0.0
        var flatB = 0.0
        var flatD = 0.0
        var bendA = 0.0
        var bendB = 0.0
        var bendD = 0.0
        var gapSquared = 0.0
        r = 0.0
        s = 0.0
        for (k in 0..2) {
            val point = sums[k] / w
            val du = (sums[ALONG_U + k] - point * rateU) / w
            val dv = (sums[ALONG_V + k] - point * rateV) / w
            val miss = p.along(k) - point
            flatA += du * du
            flatB += du * dv
            flatD += dv * dv
            r += miss * du
            s += miss * dv
            gapSquared += miss * miss
            if (bent) {
                val duu = (sums[at(2, 0) + k] - du * (2.0 * rateU) - point * sums[at(2, 0) + WEIGHT]) / w
                val duv = (sums[at(1, 1) + k] - du * rateV - dv * rateU - point * sums[at(1, 1) + WEIGHT]) / w
                val dvv = (sums[at(0, 2) + k] - dv * (2.0 * rateV) - point * sums[at(0, 2) + WEIGHT]) / w
                bendA -= miss * duu
                bendB -= miss * duv
                bendD -= miss * dvv
            }
        }
        val bentA = flatA + bendA
        val bentB = flatB + bendB
        val bentD = flatD + bendD
        val counts = bent && bentA > 0.0 && bentA * bentD - bentB * bentB > 0.0
        a = if (counts) bentA else flatA
        b = if (counts) bentB else flatB
        d = if (counts) bentD else flatD
        gap = sqrt(gapSquared)
    }

    private fun at(alongU: Int, alongV: Int): Int = (alongU * DERIVED + alongV) * HOMOGENEOUS

    private val determinant: Double get() = a * d - b * b

    /** The step along u of the step in both parameters at once; along a side closed to a point the other derivative leads. */
    val freeU: Double get() = determinant.let { if (it > 0.0) (d * r - b * s) / it else alongU(0.0) }

    /** The step along v of the step in both parameters at once. */
    val freeV: Double get() = determinant.let { if (it > 0.0) (a * s - b * r) / it else alongV(0.0) }

    /**
     * Takes the step, u kept from [lowU] to [highU] and v from [lowV] to [highV], each moved no further than [reachU] and
     * [reachV]. A step held at a side takes the other parameter's best beside it.
     */
    fun step(lowU: Double, highU: Double, lowV: Double, highV: Double) {
        val aimedU = aimed(u, freeU, reachU)
        val toU = aimedU.coerceIn(lowU, highU)
        val aimedV = aimed(v, if (toU != aimedU) alongV(toU - u) else freeV, reachV)
        val toV = aimedV.coerceIn(lowV, highV)
        u = if (toV != aimedV) aimed(u, alongU(toV - v), reachU).coerceIn(lowU, highU) else toU
        v = toV
    }

    /** The best step along u beside a step of [dv] along v. */
    fun alongU(dv: Double): Double = if (a > 0.0) (r - b * dv) / a else 0.0

    /** The best step along v beside a step of [du] along u. */
    fun alongV(du: Double): Double = if (d > 0.0) (s - b * du) / d else 0.0
}

/** The [Model] each thread sets about the points of a surface: the one of the thread that last asked is kept. */
private class Models {
    private var last: Model? = null

    /** This thread's model, set [Model.about] [point]. */
    fun about(point: Vec3, du: Vec3, dv: Vec3): Model {
        val thread = evaluatingThread()
        val mine = last?.takeIf { it.owner === thread } ?: Model(thread).also { last = it }
        return mine.about(point, du, dv)
    }
}

/**
 * A surface's search state ([Stepping]) on each thread, begun afresh for each search: one made for every search was
 * a fortieth of what a collision search left behind it. Each is written and read only by the thread that made it.
 */

private class Steppings {
    private var last: Stepping? = null

    /** This thread's search state, begun afresh at [u] and [v]. */
    fun from(u: Double, v: Double, reachU: Double, reachV: Double): Stepping {
        val thread = evaluatingThread()
        val mine = last?.takeIf { it.owner === thread }
        if (mine != null) return mine.from(u, v, reachU, reachV)
        return Stepping(u, v, reachU, reachV).also {
            it.owner = thread
            last = it
        }
    }

    /** How far from its point the last search this thread settled ended, where that was at [u] and [v]; else [otherwise]. */
    inline fun settledGap(u: Double, v: Double, otherwise: () -> Double): Double {
        val mine = last?.takeIf { it.owner === evaluatingThread() && it.anySettled }
        return if (mine != null && mine.settledU.compareTo(u) == 0 && mine.settledV.compareTo(v) == 0) mine.settledGap else otherwise()
    }
}

/**
 * Whether a search standing at [t] within stretch [i] of [stretches], whose step from there is [free], reads the surface
 * from the piece that ends there: at the stretch's end ([end]), or on a knot inside it where the pieces need only meet, the step heading
 * back. There the slopes of the piece the knot starts lead a step back wrong by as much as the two pieces' speeds differ.
 */
private fun Basis.readsBefore(t: Double, free: Double, end: Boolean, stretches: Stretches, i: Int): Boolean =
    end || (free < 0.0 && t > stretches.start(i) && t < stretches.end(i) && multiplicity(t) >= degree)

/**
 * Where stretch [i] ends for a step from [t], or where read from the piece before [t] ([before]), at [t]: the step stays
 * on that side.
 */
private fun Stretches.heldAt(i: Int, t: Double, before: Boolean): Double = if (before) minOf(t, end(i)) else end(i)

/**
 * The point and the derivatives along u and v these sums of a surface give ([BSplineSurface.framed]), by the quotient
 * rule number by number, written into [into].
 */
internal fun DoubleArray.framedInto(into: DoubleArray) {
    val w = this[WEIGHT]
    for (k in 0..2) into[Framed.POINT + k] = this[k] / w
    for ((at, to) in FRAMED_SLOPES) {
        val rate = this[at + WEIGHT]
        for (k in 0..2) into[to + k] = (this[at + k] - into[Framed.POINT + k] * rate) / w
    }
}

/** Where the sums along u and along v stand, and where [framedInto] writes each. */
private val FRAMED_SLOPES = arrayOf(ALONG_U to Framed.ALONG_U, ALONG_V to Framed.ALONG_V)

/** Where a step of [step] from [at] ends, no longer than [reach]. */
private fun aimed(at: Double, step: Double, reach: Double): Double = at + step.coerceIn(-reach, reach)

/**
 * Whether [uv], where a search for the nearest of the surface to [p] came to rest, is the nearest of all its sheet about
 * it: the point lies square off the surface there, so a ball about [p] as wide as its gap touches it, and the surface
 * bends no more sharply than half that ball within two gaps of there, so it cannot come back into the ball: no hill
 * beside hides a nearer point. Another turn of the surface that comes nearer is another sheet, sought apart. Not said
 * within reach of a point the net closes to, where the bend has no bound.
 *
 * On an open side of the surface ([SideBends]) the point may lie past the side: square off the side's own way, and off
 * the surface outward across it, never inward. The surface beside then lies inward of the side's tangent, all of it on
 * the far side from the point to first order; to second order it comes towards the point by the surface's bend times
 * the gap off the surface ([a]) and, across the side, by the surface's bend and the side's own times the gap along the
 * surface ([b]), the side's own taken within the surface: its bend off the surface is the surface's. Half a ball's bend
 * between them, as square off, keeps all of it out of the ball.
 */
private fun BSplineSurface.alone(p: Vec3, uv: Vec2): Boolean {
    val at = point(uv)
    val (du, dv) = derivatives(uv)
    val off = p - at
    val gap = off.length
    // A point on the surface has found it: nothing lies nearer.
    if (gap <= ON_SURFACE) return true
    val side = sideBends.bendNear(uv, at, 2 * gap)
    if (side == null) {
        val square = abs(off dot du) <= SQUARE_OFF * gap * du.length && abs(off dot dv) <= SQUARE_OFF * gap * dv.length
        return square && bends.fits(at, 2 * gap) { it * gap <= ALONE_BEND }
    }
    val offU = offSide(off dot du, gap * du.length, uv.x.takeIf { sideBends.open(true, it) }, spanU)
    val offV = offSide(off dot dv, gap * dv.length, uv.y.takeIf { sideBends.open(false, it) }, spanV)
    // Where the derivatives cross to nothing the net closes to the point, and the bend there has no bound.
    val normal = (du cross dv).takeIf { it.length > 0.0 }?.normalized()
    val a = normal?.let { abs(off dot it) } ?: gap
    val b = sqrt(maxOf(0.0, gap * gap - a * a))
    return normal != null && offU && offV && bends.fits(at, 2 * gap) { it * (a + b) + side * b <= ALONE_BEND }
}

/**
 * Whether a point lies off the surface as a nearest on it at [t] of [span] asks, along one parameter, its offset times
 * the derivative that way [along] of [scale]: square across, or past an open end ([t], null off one) outward, within [SQUARE_OFF].
 */
private fun offSide(along: Double, scale: Double, t: Double?, span: ClosedFloatingPointRange<Double>): Boolean = when (t) {
    span.start -> along <= SQUARE_OFF * scale
    span.endInclusive -> along >= -SQUARE_OFF * scale
    else -> abs(along) <= SQUARE_OFF * scale
}

private const val ON_SURFACE = 1e-9
private const val SQUARE_OFF = 1e-6
private const val ALONE_BEND = 0.5

/**
 * One level's row sums ([KeptLevel]), with what names them, kept by the thread that is their [owner]: rewritten in place
 * by it and read only by it, so a search on another thread reads none of them.
 */
private class LevelRows(val owner: Any) {
    var v = Double.NaN
        private set
    var key = -1
        private set
    var rows = DoubleArray(0)
        private set

    fun keep(v: Double, key: Int, from: DoubleArray, at: Int, size: Int) {
        if (rows.size != size) rows = DoubleArray(size)
        from.copyInto(rows, 0, at, at + size)
        this.v = v
        this.key = key
    }
}

/** What names the rows summed at a level of v ([KeptLevel]): the piece along u, the order and the side of a knot of v. */
private fun levelKey(pieceU: Int, order: Int, beforeV: Boolean): Int = (pieceU * DERIVED + order) * 2 + if (beforeV) 1 else 0

/**
 * A surface's net summed along v at one level of v: asked twice running at
 * one level, as a face's volume is summed across u at each point of its edge, the sums along v are kept and each further
 * point along u sums only across them.
 */
private class KeptLevel {
    private var level: LevelRows? = null

    // The level and key of the last rows summed: a hint only, whether to keep the next.
    private var seenV = Double.NaN
    private var seenKey = -1

    val summed: Long get() = rowsSummed.count

    private val rowsSummed = WorkCounted()

    /** Into [sums] from [at], the row sums at [v] that [key] names where this thread keeps them: whether it does. */
    fun read(sums: DoubleArray, v: Double, key: Int, at: Int): Boolean {
        val known = level ?: return false
        if (known.v != v || known.key != key || known.owner !== evaluatingThread()) return false
        known.rows.copyInto(sums, at)
        return true
    }

    /** The row sums at [v] that [key] names, just summed into the [size] places of [sums] from [at]: kept if asked twice running. */
    fun summed(sums: DoubleArray, v: Double, key: Int, at: Int, size: Int) {
        rowsSummed.add()
        if (seenV == v && seenKey == key) {
            val thread = evaluatingThread()
            (level?.takeIf { it.owner === thread } ?: LevelRows(thread).also { level = it }).keep(v, key, sums, at, size)
        }
        seenV = v
        seenKey = key
    }
}

/**
 * A surface's control points each times its weight, with the weights: its points in four dimensions, rows of [net]
 * along u. Every point and distance on the surface is summed here, so it adds in place and makes nothing.
 */
private class WeightedNet(net: List<List<Vec3>>, weights: List<List<Double>>?, private val degreeU: Int, private val degreeV: Int) {
    private val columns = net.first().size
    private val ws = weights?.let { rows -> DoubleArray(net.size * columns) { rows[it / columns][it % columns] } }
    private val xyz = DoubleArray(net.size * columns * AXES).also { out ->
        for (i in net.indices) {
            val row = net[i]
            val base = i * columns
            for (j in 0 until columns) {
                val idx = base + j
                val w = ws?.get(idx) ?: 1.0
                val p = row[j]
                val at = idx * AXES
                out[at] = p.x * w
                out[at + 1] = p.y * w
                out[at + 2] = p.z * w
            }
        }
    }

    private val unweightedRows = UnweightedRows(xyz, columns, degreeU, degreeV)

    /**
     * The rows of the net from the point at [first] on, each summed along v under the functions [sums] holds from
     * [inV], once for each derivative along v up to [order], into the places from [rows]; [across] sums those along u.
     * Summed whole for each derivative, the net was read six times over.
     */
    fun rows(sums: DoubleArray, first: Int, inV: Int, rows: Int, order: Int) {
        val weights = ws
        if (weights == null) {
            if (!unweightedRows.sum(sums, first, inV, rows, order)) rowsGeneral(sums, first, inV, rows, order)
            return
        }
        when (order) {
            1 -> rowsOrder1(sums, weights, first, inV, rows)
            2 -> rowsOrder2(sums, weights, first, inV, rows)
            else -> rowsGeneral(sums, first, inV, rows, order)
        }
    }

    private fun rowsOrder1(sums: DoubleArray, weights: DoubleArray, first: Int, inV: Int, rows: Int) {
        val strideV = degreeV + 1
        val rowStride = 2 * HOMOGENEOUS
        for (i in 0..degreeU) {
            val start = first + i * columns
            val o0 = rows + i * rowStride
            val o1 = o0 + HOMOGENEOUS
            var x0 = 0.0
            var y0 = 0.0
            var z0 = 0.0
            var w0 = 0.0
            var x1 = 0.0
            var y1 = 0.0
            var z1 = 0.0
            var w1 = 0.0
            var at = start * AXES
            for (j in 0..degreeV) {
                val x = xyz[at]
                val y = xyz[at + 1]
                val z = xyz[at + 2]
                val w = weights[start + j]
                val n0 = sums[inV + j]
                val n1 = sums[inV + strideV + j]
                x0 += x * n0
                y0 += y * n0
                z0 += z * n0
                w0 += w * n0
                x1 += x * n1
                y1 += y * n1
                z1 += z * n1
                w1 += w * n1
                at += AXES
            }
            sums.writeHomogeneous(o0, x0, y0, z0, w0)
            sums.writeHomogeneous(o1, x1, y1, z1, w1)
        }
    }

    private fun rowsOrder2(sums: DoubleArray, weights: DoubleArray, first: Int, inV: Int, rows: Int) {
        val strideV = degreeV + 1
        val rowStride = DERIVED * HOMOGENEOUS
        for (i in 0..degreeU) {
            val start = first + i * columns
            val o0 = rows + i * rowStride
            val o1 = o0 + HOMOGENEOUS
            val o2 = o1 + HOMOGENEOUS
            var x0 = 0.0
            var y0 = 0.0
            var z0 = 0.0
            var w0 = 0.0
            var x1 = 0.0
            var y1 = 0.0
            var z1 = 0.0
            var w1 = 0.0
            var x2 = 0.0
            var y2 = 0.0
            var z2 = 0.0
            var w2 = 0.0
            var at = start * AXES
            for (j in 0..degreeV) {
                val x = xyz[at]
                val y = xyz[at + 1]
                val z = xyz[at + 2]
                val w = weights[start + j]
                val n0 = sums[inV + j]
                val n1 = sums[inV + strideV + j]
                val n2 = sums[inV + 2 * strideV + j]
                x0 += x * n0
                y0 += y * n0
                z0 += z * n0
                w0 += w * n0
                x1 += x * n1
                y1 += y * n1
                z1 += z * n1
                w1 += w * n1
                x2 += x * n2
                y2 += y * n2
                z2 += z * n2
                w2 += w * n2
                at += AXES
            }
            sums.writeHomogeneous(o0, x0, y0, z0, w0)
            sums.writeHomogeneous(o1, x1, y1, z1, w1)
            sums.writeHomogeneous(o2, x2, y2, z2, w2)
        }
    }

    private fun rowsGeneral(sums: DoubleArray, first: Int, inV: Int, rows: Int, order: Int) {
        val strideV = degreeV + 1
        for (i in 0..degreeU) {
            for (alongV in 0..order) {
                row(
                    sums,
                    rows + (i * (order + 1) + alongV) * HOMOGENEOUS,
                    first + i * columns,
                    inV + alongV * strideV,
                )
            }
        }
    }

    /** The rows' sums from [rows] on summed across u under the functions [sums] holds from [inU], into the head of [sums]. */
    fun across(sums: DoubleArray, inU: Int, rows: Int, order: Int) {
        when (order) {
            1 -> acrossOrder1(sums, inU, rows)
            2 -> acrossOrder2(sums, inU, rows)
            else -> acrossGeneral(sums, inU, rows, order)
        }
    }

    private fun acrossOrder1(sums: DoubleArray, inU: Int, rows: Int) {
        val strideU = degreeU + 1
        val stride = 2 * HOMOGENEOUS
        var x00 = 0.0
        var y00 = 0.0
        var z00 = 0.0
        var w00 = 0.0
        var x01 = 0.0
        var y01 = 0.0
        var z01 = 0.0
        var w01 = 0.0
        var x10 = 0.0
        var y10 = 0.0
        var z10 = 0.0
        var w10 = 0.0
        for (i in 0..degreeU) {
            val n0 = sums[inU + i]
            val n1 = sums[inU + strideU + i]
            val at0 = rows + i * stride
            val rx0 = sums[at0]
            val ry0 = sums[at0 + 1]
            val rz0 = sums[at0 + 2]
            val rw0 = sums[at0 + WEIGHT]
            x00 += rx0 * n0
            y00 += ry0 * n0
            z00 += rz0 * n0
            w00 += rw0 * n0
            x10 += rx0 * n1
            y10 += ry0 * n1
            z10 += rz0 * n1
            w10 += rw0 * n1
            val at1 = at0 + HOMOGENEOUS
            x01 += sums[at1] * n0
            y01 += sums[at1 + 1] * n0
            z01 += sums[at1 + 2] * n0
            w01 += sums[at1 + WEIGHT] * n0
        }
        sums.writeHomogeneous(0, x00, y00, z00, w00)
        sums.writeHomogeneous(HOMOGENEOUS, x01, y01, z01, w01)
        sums.writeHomogeneous(DERIVED * HOMOGENEOUS, x10, y10, z10, w10)
    }

    private fun acrossOrder2(sums: DoubleArray, inU: Int, rows: Int) {
        acrossOrder2AlongU(sums, inU, rows)
        acrossOrder2HigherV(sums, inU, rows)
    }

    private fun acrossOrder2AlongU(sums: DoubleArray, inU: Int, rows: Int) {
        val strideU = degreeU + 1
        val stride = DERIVED * HOMOGENEOUS
        var x00 = 0.0
        var y00 = 0.0
        var z00 = 0.0
        var w00 = 0.0
        var x10 = 0.0
        var y10 = 0.0
        var z10 = 0.0
        var w10 = 0.0
        var x20 = 0.0
        var y20 = 0.0
        var z20 = 0.0
        var w20 = 0.0
        for (i in 0..degreeU) {
            val n0 = sums[inU + i]
            val n1 = sums[inU + strideU + i]
            val n2 = sums[inU + 2 * strideU + i]
            val at0 = rows + i * stride
            val rx0 = sums[at0]
            val ry0 = sums[at0 + 1]
            val rz0 = sums[at0 + 2]
            val rw0 = sums[at0 + WEIGHT]
            x00 += rx0 * n0
            y00 += ry0 * n0
            z00 += rz0 * n0
            w00 += rw0 * n0
            x10 += rx0 * n1
            y10 += ry0 * n1
            z10 += rz0 * n1
            w10 += rw0 * n1
            x20 += rx0 * n2
            y20 += ry0 * n2
            z20 += rz0 * n2
            w20 += rw0 * n2
        }
        sums.writeHomogeneous(0, x00, y00, z00, w00)
        sums.writeHomogeneous(DERIVED * HOMOGENEOUS, x10, y10, z10, w10)
        sums.writeHomogeneous(2 * DERIVED * HOMOGENEOUS, x20, y20, z20, w20)
    }

    private fun acrossOrder2HigherV(sums: DoubleArray, inU: Int, rows: Int) {
        val strideU = degreeU + 1
        val stride = DERIVED * HOMOGENEOUS
        var x01 = 0.0
        var y01 = 0.0
        var z01 = 0.0
        var w01 = 0.0
        var x11 = 0.0
        var y11 = 0.0
        var z11 = 0.0
        var w11 = 0.0
        var x02 = 0.0
        var y02 = 0.0
        var z02 = 0.0
        var w02 = 0.0
        for (i in 0..degreeU) {
            val n0 = sums[inU + i]
            val n1 = sums[inU + strideU + i]
            val at1 = rows + i * stride + HOMOGENEOUS
            val rx1 = sums[at1]
            val ry1 = sums[at1 + 1]
            val rz1 = sums[at1 + 2]
            val rw1 = sums[at1 + WEIGHT]
            x01 += rx1 * n0
            y01 += ry1 * n0
            z01 += rz1 * n0
            w01 += rw1 * n0
            x11 += rx1 * n1
            y11 += ry1 * n1
            z11 += rz1 * n1
            w11 += rw1 * n1
            val at2 = at1 + HOMOGENEOUS
            x02 += sums[at2] * n0
            y02 += sums[at2 + 1] * n0
            z02 += sums[at2 + 2] * n0
            w02 += sums[at2 + WEIGHT] * n0
        }
        sums.writeHomogeneous(HOMOGENEOUS, x01, y01, z01, w01)
        sums.writeHomogeneous(2 * HOMOGENEOUS, x02, y02, z02, w02)
        sums.writeHomogeneous((DERIVED + 1) * HOMOGENEOUS, x11, y11, z11, w11)
    }

    private fun acrossGeneral(sums: DoubleArray, inU: Int, rows: Int, order: Int) {
        val strideU = degreeU + 1
        val stride = (order + 1) * HOMOGENEOUS
        for (alongU in 0..order) {
            for (alongV in 0..order - alongU) {
                val into = (alongU * DERIVED + alongV) * HOMOGENEOUS
                across(sums, into, rows + alongV * HOMOGENEOUS, stride, inU + alongU * strideU)
            }
        }
    }

    private fun DoubleArray.writeHomogeneous(at: Int, x: Double, y: Double, z: Double, w: Double) = writeHomogeneousSlot(at, x, y, z, w)

    /** Into [sums] at [into], the row of the net from [start] on under the functions [sums] holds from [functions]. */
    private fun row(sums: DoubleArray, into: Int, start: Int, functions: Int) {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var weight = 0.0
        var at = start * AXES
        for (j in 0..degreeV) {
            val n = sums[functions + j]
            x += xyz[at] * n
            y += xyz[at + 1] * n
            z += xyz[at + 2] * n
            weight += (ws?.get(start + j) ?: 1.0) * n
            at += AXES
        }
        sums[into] = x
        sums[into + 1] = y
        sums[into + 2] = z
        sums[into + WEIGHT] = weight
    }

    /** Into [sums] at [into], the rows' sums from [from] on, [stride] apart, under the functions [sums] holds from [functions]. */
    private fun across(sums: DoubleArray, into: Int, from: Int, stride: Int, functions: Int) {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var weight = 0.0
        for (i in 0..degreeU) {
            val n = sums[functions + i]
            val at = from + i * stride
            x += sums[at] * n
            y += sums[at + 1] * n
            z += sums[at + 2] * n
            weight += sums[at + WEIGHT] * n
        }
        sums[into] = x
        sums[into + 1] = y
        sums[into + 2] = z
        sums[into + WEIGHT] = weight
    }
}

private fun DoubleArray.writeHomogeneousSlot(at: Int, x: Double, y: Double, z: Double, w: Double) {
    this[at] = x
    this[at + 1] = y
    this[at + 2] = z
    this[at + WEIGHT] = w
}

private class UnweightedRows(private val xyz: DoubleArray, private val columns: Int, private val degreeU: Int, private val degreeV: Int) {
    private val rowValues = columns * AXES

    fun sum(sums: DoubleArray, first: Int, inV: Int, rows: Int, order: Int): Boolean {
        when (order) {
            1 -> when (degreeV) {
                1 -> order1Deg1(sums, first, inV, rows)
                2 -> order1Deg2(sums, first, inV, rows)
                DERIVED -> order1Deg3(sums, first, inV, rows)
                else -> order1General(sums, first, inV, rows)
            }
            2 -> when (degreeV) {
                1 -> order2Deg1(sums, first, inV, rows)
                2 -> order2Deg2(sums, first, inV, rows)
                DERIVED -> order2Deg3(sums, first, inV, rows)
                else -> order2General(sums, first, inV, rows)
            }
            else -> return false
        }
        return true
    }

    private fun order1Deg1(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n10 = sums[inV + 2]
        val n11 = sums[inV + DERIVED]
        val w0 = n00 + n01
        val w1 = n10 + n11
        val rowStride = 2 * HOMOGENEOUS
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val x0 = xyz[at]
            val y0 = xyz[at + 1]
            val z0 = xyz[at + 2]
            val x1 = xyz[at + AXES]
            val y1 = xyz[at + AXES + 1]
            val z1 = xyz[at + AXES + 2]
            sums.writeHomogeneousSlot(o0, x0 * n00 + x1 * n01, y0 * n00 + y1 * n01, z0 * n00 + z1 * n01, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, x0 * n10 + x1 * n11, y0 * n10 + y1 * n11, z0 * n10 + z1 * n11, w1)
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order1Deg2(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n02 = sums[inV + 2]
        val n10 = sums[inV + DERIVED]
        val n11 = sums[inV + DERIVED + 1]
        val n12 = sums[inV + DERIVED + 2]
        val w0 = n00 + n01 + n02
        val w1 = n10 + n11 + n12
        val rowStride = 2 * HOMOGENEOUS
        val twoAxes = 2 * AXES
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val ax = xyz[at]
            val ay = xyz[at + 1]
            val az = xyz[at + 2]
            val bx = xyz[at + AXES]
            val by = xyz[at + AXES + 1]
            val bz = xyz[at + AXES + 2]
            val cx = xyz[at + twoAxes]
            val cy = xyz[at + twoAxes + 1]
            val cz = xyz[at + twoAxes + 2]
            sums.writeHomogeneousSlot(
                o0,
                ax * n00 + bx * n01 + cx * n02,
                ay * n00 + by * n01 + cy * n02,
                az * n00 + bz * n01 + cz * n02,
                w0,
            )
            sums.writeHomogeneousSlot(
                o0 + HOMOGENEOUS,
                ax * n10 + bx * n11 + cx * n12,
                ay * n10 + by * n11 + cy * n12,
                az * n10 + bz * n11 + cz * n12,
                w1,
            )
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order1Deg3(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n02 = sums[inV + 2]
        val n03 = sums[inV + DERIVED]
        val s1 = inV + HOMOGENEOUS
        val n10 = sums[s1]
        val n11 = sums[s1 + 1]
        val n12 = sums[s1 + 2]
        val n13 = sums[s1 + DERIVED]
        val w0 = n00 + n01 + n02 + n03
        val w1 = n10 + n11 + n12 + n13
        val rowStride = 2 * HOMOGENEOUS
        val twoAxes = 2 * AXES
        val threeAxes = DERIVED * AXES
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val x0 = xyz[at] * n00 + xyz[at + AXES] * n01 + xyz[at + twoAxes] * n02 + xyz[at + threeAxes] * n03
            val y0 = xyz[at + 1] * n00 + xyz[at + AXES + 1] * n01 + xyz[at + twoAxes + 1] * n02 + xyz[at + threeAxes + 1] * n03
            val z0 = xyz[at + 2] * n00 + xyz[at + AXES + 2] * n01 + xyz[at + twoAxes + 2] * n02 + xyz[at + threeAxes + 2] * n03
            val x1 = xyz[at] * n10 + xyz[at + AXES] * n11 + xyz[at + twoAxes] * n12 + xyz[at + threeAxes] * n13
            val y1 = xyz[at + 1] * n10 + xyz[at + AXES + 1] * n11 + xyz[at + twoAxes + 1] * n12 + xyz[at + threeAxes + 1] * n13
            val z1 = xyz[at + 2] * n10 + xyz[at + AXES + 2] * n11 + xyz[at + twoAxes + 2] * n12 + xyz[at + threeAxes + 2] * n13
            sums.writeHomogeneousSlot(o0, x0, y0, z0, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, x1, y1, z1, w1)
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order1General(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val strideV = degreeV + 1
        val rowStride = 2 * HOMOGENEOUS
        for (i in 0..degreeU) {
            var at = (first + i * columns) * AXES
            val o0 = rows + i * rowStride
            var x0 = 0.0
            var y0 = 0.0
            var z0 = 0.0
            var w0 = 0.0
            var x1 = 0.0
            var y1 = 0.0
            var z1 = 0.0
            var w1 = 0.0
            for (j in 0..degreeV) {
                val x = xyz[at]
                val y = xyz[at + 1]
                val z = xyz[at + 2]
                val n0 = sums[inV + j]
                val n1 = sums[inV + strideV + j]
                x0 += x * n0
                y0 += y * n0
                z0 += z * n0
                w0 += n0
                x1 += x * n1
                y1 += y * n1
                z1 += z * n1
                w1 += n1
                at += AXES
            }
            sums.writeHomogeneousSlot(o0, x0, y0, z0, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, x1, y1, z1, w1)
        }
    }

    private fun order2Deg1(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n10 = sums[inV + 2]
        val n11 = sums[inV + DERIVED]
        val w0 = n00 + n01
        val w1 = n10 + n11
        val rowStride = DERIVED * HOMOGENEOUS
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val ax = xyz[at]
            val ay = xyz[at + 1]
            val az = xyz[at + 2]
            val bx = xyz[at + AXES]
            val by = xyz[at + AXES + 1]
            val bz = xyz[at + AXES + 2]
            sums.writeHomogeneousSlot(o0, ax * n00 + bx * n01, ay * n00 + by * n01, az * n00 + bz * n01, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, ax * n10 + bx * n11, ay * n10 + by * n11, az * n10 + bz * n11, w1)
            sums.writeHomogeneousSlot(o0 + 2 * HOMOGENEOUS, 0.0, 0.0, 0.0, 0.0)
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order2Deg2(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n02 = sums[inV + 2]
        val n10 = sums[inV + DERIVED]
        val n11 = sums[inV + DERIVED + 1]
        val n12 = sums[inV + DERIVED + 2]
        val s2 = inV + 2 * DERIVED
        val n20 = sums[s2]
        val n21 = sums[s2 + 1]
        val n22 = sums[s2 + 2]
        val w0 = n00 + n01 + n02
        val w1 = n10 + n11 + n12
        val w2 = n20 + n21 + n22
        val rowStride = DERIVED * HOMOGENEOUS
        val twoAxes = 2 * AXES
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val ax = xyz[at]
            val ay = xyz[at + 1]
            val az = xyz[at + 2]
            val bx = xyz[at + AXES]
            val by = xyz[at + AXES + 1]
            val bz = xyz[at + AXES + 2]
            val cx = xyz[at + twoAxes]
            val cy = xyz[at + twoAxes + 1]
            val cz = xyz[at + twoAxes + 2]
            sums.writeHomogeneousSlot(
                o0,
                ax * n00 + bx * n01 + cx * n02,
                ay * n00 + by * n01 + cy * n02,
                az * n00 + bz * n01 + cz * n02,
                w0,
            )
            sums.writeHomogeneousSlot(
                o0 + HOMOGENEOUS,
                ax * n10 + bx * n11 + cx * n12,
                ay * n10 + by * n11 + cy * n12,
                az * n10 + bz * n11 + cz * n12,
                w1,
            )
            sums.writeHomogeneousSlot(
                o0 + 2 * HOMOGENEOUS,
                ax * n20 + bx * n21 + cx * n22,
                ay * n20 + by * n21 + cy * n22,
                az * n20 + bz * n21 + cz * n22,
                w2,
            )
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order2Deg3(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val n00 = sums[inV]
        val n01 = sums[inV + 1]
        val n02 = sums[inV + 2]
        val n03 = sums[inV + DERIVED]
        val s1 = inV + HOMOGENEOUS
        val n10 = sums[s1]
        val n11 = sums[s1 + 1]
        val n12 = sums[s1 + 2]
        val n13 = sums[s1 + DERIVED]
        val s2 = s1 + HOMOGENEOUS
        val n20 = sums[s2]
        val n21 = sums[s2 + 1]
        val n22 = sums[s2 + 2]
        val n23 = sums[s2 + DERIVED]
        val w0 = n00 + n01 + n02 + n03
        val w1 = n10 + n11 + n12 + n13
        val w2 = n20 + n21 + n22 + n23
        val rowStride = DERIVED * HOMOGENEOUS
        val twoAxes = 2 * AXES
        val threeAxes = DERIVED * AXES
        var at = first * AXES
        var o0 = rows
        for (i in 0..degreeU) {
            val x0 = xyz[at] * n00 + xyz[at + AXES] * n01 + xyz[at + twoAxes] * n02 + xyz[at + threeAxes] * n03
            val y0 = xyz[at + 1] * n00 + xyz[at + AXES + 1] * n01 + xyz[at + twoAxes + 1] * n02 + xyz[at + threeAxes + 1] * n03
            val z0 = xyz[at + 2] * n00 + xyz[at + AXES + 2] * n01 + xyz[at + twoAxes + 2] * n02 + xyz[at + threeAxes + 2] * n03
            val x1 = xyz[at] * n10 + xyz[at + AXES] * n11 + xyz[at + twoAxes] * n12 + xyz[at + threeAxes] * n13
            val y1 = xyz[at + 1] * n10 + xyz[at + AXES + 1] * n11 + xyz[at + twoAxes + 1] * n12 + xyz[at + threeAxes + 1] * n13
            val z1 = xyz[at + 2] * n10 + xyz[at + AXES + 2] * n11 + xyz[at + twoAxes + 2] * n12 + xyz[at + threeAxes + 2] * n13
            val x2 = xyz[at] * n20 + xyz[at + AXES] * n21 + xyz[at + twoAxes] * n22 + xyz[at + threeAxes] * n23
            val y2 = xyz[at + 1] * n20 + xyz[at + AXES + 1] * n21 + xyz[at + twoAxes + 1] * n22 + xyz[at + threeAxes + 1] * n23
            val z2 = xyz[at + 2] * n20 + xyz[at + AXES + 2] * n21 + xyz[at + twoAxes + 2] * n22 + xyz[at + threeAxes + 2] * n23
            sums.writeHomogeneousSlot(o0, x0, y0, z0, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, x1, y1, z1, w1)
            sums.writeHomogeneousSlot(o0 + 2 * HOMOGENEOUS, x2, y2, z2, w2)
            at += rowValues
            o0 += rowStride
        }
    }

    private fun order2General(sums: DoubleArray, first: Int, inV: Int, rows: Int) {
        val strideV = degreeV + 1
        val rowStride = DERIVED * HOMOGENEOUS
        for (i in 0..degreeU) {
            var at = (first + i * columns) * AXES
            val o0 = rows + i * rowStride
            var x0 = 0.0
            var y0 = 0.0
            var z0 = 0.0
            var w0 = 0.0
            var x1 = 0.0
            var y1 = 0.0
            var z1 = 0.0
            var w1 = 0.0
            var x2 = 0.0
            var y2 = 0.0
            var z2 = 0.0
            var w2 = 0.0
            for (j in 0..degreeV) {
                val x = xyz[at]
                val y = xyz[at + 1]
                val z = xyz[at + 2]
                val n0 = sums[inV + j]
                val n1 = sums[inV + strideV + j]
                val n2 = sums[inV + 2 * strideV + j]
                x0 += x * n0
                y0 += y * n0
                z0 += z * n0
                w0 += n0
                x1 += x * n1
                y1 += y * n1
                z1 += z * n1
                w1 += n1
                x2 += x * n2
                y2 += y * n2
                z2 += z * n2
                w2 += n2
                at += AXES
            }
            sums.writeHomogeneousSlot(o0, x0, y0, z0, w0)
            sums.writeHomogeneousSlot(o0 + HOMOGENEOUS, x1, y1, z1, w1)
            sums.writeHomogeneousSlot(o0 + 2 * HOMOGENEOUS, x2, y2, z2, w2)
        }
    }
}

/** The same surface, read from a file stating its solid's [accuracy] ([BSplineSurface.fileAccuracy]). */
fun BSplineSurface.readTo(accuracy: Double): BSplineSurface = copy().also {
    it.shapeRead = shapeRead
    it.fileAccuracy = accuracy
}

private fun BSplineSurface.slicedIntoPieces(
    alongU: List<Pair<List<Double>, Int>>,
    alongV: List<Pair<List<Double>, Int>>,
): List<BSplineSurface> = alongU.flatMap { (inU, row) ->
    alongV.map { (inV, column) ->
        val (rows, columns) = (row until row + inU.size - degreeU - 1) to (column until column + inV.size - degreeV - 1)
        BSplineSurface(
            degreeU,
            degreeV,
            inU,
            inV,
            net.slice(rows).map { it.slice(columns) },
            weights?.slice(rows)?.map { it.slice(columns) },
        )
    }
}

private fun BSplineSurface.withKnotAlongU(t: Double, shares: List<Double>): BSplineSurface {
    val lifted = net.indices.map { i -> net[i].indices.map { j -> (weights?.get(i)?.get(j) ?: 1.0).let { net[i][j] * it to it } } }
    val remade = shares.mapIndexed { i, share ->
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

/** Records [uv] as [p]'s known exact parameters without running a Newton search. */
internal fun BSplineSurface.knownAt(p: Vec3, uv: Vec2) {
    settledNear = p to uv
}

/** Whether this is [other] run on past its borders, or both are one surface run on. */
internal fun BSplineSurface.runsOn(other: BSplineSurface): Boolean = ranOnFrom.let { it != null && (it == other || it == other.ranOnFrom) }

/**
 * [distanceHessian]'s form along [along], `aᵀ H a`, worked number by number: a point's every step onto a curve two
 * surfaces meet in asks it of both, and the matrices, pairs and lists each made were most of the garbage a collision
 * search's traces left. Past a side, where [hessian] measures the bend, that measure's form.
 */
internal fun BSplineSurface.distanceBendAlong(p: Vec3, along: Vec3): Double {
    val uv = parameters(p)
    val at = bendScratch.get().also { framed(uv.x, uv.y, it, secondOrder = true) }
    val normal = normal(uv)
    val offset = Vec3(p.x - at[CurvedAt.POINT], p.y - at[CurvedAt.POINT + 1], p.z - at[CurvedAt.POINT + 2])
    val pastU = periodU == null && (uv.x <= spanU.start || uv.x >= spanU.endInclusive)
    val pastV = uv.y <= spanV.start || uv.y >= spanV.endInclusive
    if ((pastU || pastV) && standsSideways(offset, normal, p)) return hessian(p).form(along)
    return distanceBendAlong(at, normal, offset dot normal, along)
}

private fun borderGradient(surface: BSplineSurface, p: Vec3, uv: Vec2): Vec3 {
    val pastU = surface.periodU == null && (uv.x <= surface.spanU.start || uv.x >= surface.spanU.endInclusive)
    val pastV = uv.y <= surface.spanV.start || uv.y >= surface.spanV.endInclusive
    if (pastU == pastV) return surface.normal(uv)
    val at = bendScratch.get().also { surface.framed(uv.x, uv.y, it, secondOrder = true) }
    val du = at.vectorAt(CurvedAt.ALONG_U)
    val dv = at.vectorAt(CurvedAt.ALONG_V)
    val cross = du cross dv
    if (cross.length == 0.0) return surface.normal(uv)
    val normal = cross.normalized()
    val along = if (pastU) dv else du
    val bend = at.vectorAt(if (pastU) CurvedAt.VV else CurvedAt.UU)
    val across = if (pastU) du else dv
    val mixed = at.vectorAt(CurvedAt.UV)
    val offset = Vec3(p.x - at[CurvedAt.POINT], p.y - at[CurvedAt.POINT + 1], p.z - at[CurvedAt.POINT + 2])
    val e = along dot along
    val f = along dot across
    val g = across dot across
    val a = offset dot along
    val b = offset dot across
    val inAlong = (g * a - f * b) / (e * g - f * f)
    val inAcross = (e * b - f * a) / (e * g - f * f)
    val turned = -(inAlong * (normal dot bend) + inAcross * (normal dot mixed))
    return normal + along * (turned / (e - (offset dot bend)))
}

/** How much work is done on spline curves, counted and never timed. */
internal object SplineWork {
    /** How many pieces were searched for where they turn along a plane's normal ([BSplineCurve.stopsAcross]). */
    var piecesSearched: Long = 0L
}
