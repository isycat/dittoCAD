package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.math.ulp

// How two nearly flush surfaces bend relative to each other along the curve where they meet (docs/design/kb41-bend-together.md).
//
// Where the surfaces cross at sine s, the curve's curvature κ over an arc of length a obeys
// |κ|²s² ≤ (tᵀDt)² + 2|A||B|s², D = H_a − σH_b the difference of the two distances' Hessians (σ the sign that makes
// the normals agree). D at the step's start is known exactly; how far it moves over the arc is held by a proven
// bound on the third derivatives of each surface over a box of parameters the arc cannot leave. So the step the
// walk may take grows as √s where the sharpest-bend proof grows as s.

/** How a surface's distance Hessian sits at a point ([at], whose size is [bend]) and how far it can move over a reach. */
internal class BendHeld(val at: Matrix3, val bend: Double, private val spreadOf: (Double, Vec3) -> Double?) {
    /** How far the Hessian can move over [reach] along a path starting along [tangent]; null when no box holds it. */
    fun spread(reach: Double, tangent: Vec3): Double? = spreadOf(reach, tangent)
}

/** Both surfaces' [BendHeld] at one meeting point, read once per point. */
internal class BendsHeld(val first: BendHeld?, val second: BendHeld?)

/**
 * The curvature the meeting curve can have over [arc] from [at] heading along [tangent], times [arc], when the two
 * surfaces' relative bend proves it under [PIECE_BEND]; null when it does not.
 */
internal fun Meeting.turnTogether(at: OnSheets, tangent: Vec3, arc: Double): Double? {
    if (arc <= at.provenArc) return at.provenBend * arc
    return together(at, tangent, arc)?.let { risen(it::turn) }?.also {
        at.provenArc = arc
        at.provenBend = it / arc
    }
}

/** Both surfaces' [BendHeld] at [at], read once a point; null where either has none. */
private fun Meeting.heldAt(at: OnSheets): Pair<BendHeld, BendHeld>? {
    val held = at.bendsHeld ?: BendsHeld(
        first.bendHeld(at.point, at.firstAt ?: at.first),
        second.bendHeld(at.point, at.secondAt ?: at.second),
    ).also { at.bendsHeld = it }
    return held.first?.let { a -> held.second?.let { a to it } }
}

/** What [turnTogether] reads at [at] for an arc of [arc] along [tangent]; null where no spread is known or the arc could turn the surfaces past square. */
private fun Meeting.together(at: OnSheets, tangent: Vec3, arc: Double): Together? {
    val (a, b) = heldAt(at) ?: return null
    val spreadA = a.spread(arc, tangent) ?: return null
    val spreadB = b.spread(arc, tangent) ?: return null
    val normalA = checkNotNull(at.firstGradient)
    val sign = if (normalA dot checkNotNull(at.secondGradient) < 0.0) -1.0 else 1.0
    val apart = a.at + b.at * -sign
    val pushed = apart * tangent
    return Together(
        sine = across(at).length,
        arc = arc,
        apart = Apart(abs(tangent dot pushed), pushed.length, apart.frobenius, (normalA - checkNotNull(at.secondGradient) * sign).length),
        spread = spreadA + spreadB,
        bendA = a.bend + spreadA,
        bendB = b.bend + spreadB,
    ).takeIf { asin(minOf(1.0, it.sine)) + it.turning <= PI / 2 }
}

/** How the surfaces differ at a point: [along] is |tᵀDt| along the tangent t, [sideways] |Dt|, [size] D's Frobenius size, [gap] |n_a − σn_b|. */
private class Apart(val along: Double, val sideways: Double, val size: Double, val gap: Double)

/**
 * The two surfaces' relative bend at a point, for an arc of [arc]: [apart] D there, [spread] how far D can move over
 * the arc, [bendA] and [bendB] the most each Hessian can be over it.
 */
private class Together(
    val sine: Double,
    val arc: Double,
    private val apart: Apart,
    val spread: Double,
    val bendA: Double,
    val bendB: Double,
) {
    val turning = arc * (bendA + bendB)

    /**
     * The arc's curvature times the arc when the tangent stays within [m] of where it starts: the crossing sine falls at
     * most by the arc times how fast the normals part, and tᵀDt moves by the turn of t and the spread of D.
     */
    fun turn(m: Double): Double {
        val (along, sideways, size) = Triple(apart.along, apart.sideways, apart.size)
        val least = sine - arc * (sideways + size * m + spread + bendA * (apart.gap + turning))
        val differ = along + 2 * sideways * m + size * m * m + spread
        return if (least <=
            0.0
        ) {
            Double.POSITIVE_INFINITY
        } else {
            arc * sqrt(differ * differ / (least * least) + 2 * bendA * bendB) * TOGETHER_ROUNDED
        }
    }
}

/** The least m with turn(m) ≤ m, found as [turnAlong] finds it, when it stays within [PIECE_BEND]; else null. */
private inline fun risen(turn: (Double) -> Double): Double? {
    var m = 0.0
    var next = turn(m)
    while (next.isFinite() && next <= PIECE_BEND && next > m) {
        stillWanted()
        val past = next + (next - m)
        val proven = turn(past)
        if (proven < past) return proven.takeIf { it <= PIECE_BEND }
        m = next
        next = turn(m)
    }
    return m.takeIf { m > 0.0 && next < m }
}

/**
 * True when the old sharpest-bend proof cannot pass a step of [arc] at [sine] here: both surfaces' bends at the
 * point already turn the curve past [PIECE_BEND] over the sine, and nothing else (tubes, bends along) could help it.
 */
internal fun Meeting.sharpestCannot(at: OnSheets, arc: Double, sine: Double): Boolean = tubes == null && !bendsAlong &&
    heldAt(at)?.let { (a, b) -> arc * (a.bend + b.bend) / sqrt(2.0) * (1.0 - ROUNDING) > PIECE_BEND * sine } == true

/** How this surface's distance Hessian sits at [p] and moves about it; null where no proof is known. */
internal fun Surface.bendHeld(p: Vec3, uv: Vec2?): BendHeld? = when (this) {
    is Plane -> BendHeld(Matrix3.ZERO, 0.0) { _, _ -> 0.0 }
    is BSplineSurface -> (uv ?: parameters(p)).takeIf { it.isFinite && beyond(p, it) == 0.0 }?.let { heldOn(this, it, 0.0, 1.0) }
    is OffsetSurface -> (uv ?: parameters(p)).takeIf { it.isFinite && beyond(p, it) == 0.0 }?.let { at ->
        val curved = base.curved(at)
        val normal = (curved.du cross curved.dv).takeIf { it.length > 0.0 }?.normalized() ?: return null
        val along = if ((p - curved.point) dot normal < 0.0) -abs(distance) else abs(distance)
        val (du, dv) = derivatives(at)
        heldOn(base, at, along, if ((du cross dv) dot base.normal(at) < 0.0) -1.0 else 1.0)
    }
    else -> null
}

/**
 * The Hessian of the distance to the sheet [along] off [base] (seen from [side]) at [uv], and how far it moves over a
 * reach: the parameter box the path can reach is grown until it holds itself, then the third-derivative bounds of the
 * base over that box bound the move.
 */
private fun heldOn(base: BSplineSurface, uv: Vec2, along: Double, side: Double): BendHeld? {
    stillWanted()
    val chart = base.spanIndexAt(uv)?.let { Chart.of(base.curved(uv)) } ?: return null
    val middle = chart.at(along, side) ?: return null
    var kept: Pair<DoubleArray, Chart>? = null
    val boundedOver = { around: DoubleArray ->
        kept?.takeIf { (box) -> around[0] <= box[0] && around[1] <= box[1] }?.second ?: run {
            val (aroundU, aroundV) = chart.reach(around[0], around[1])
            val part = ParameterSpan(uv.x - aroundU, uv.x + aroundU, uv.y - aroundV, uv.y + aroundV)
            base.boundsOver(part, chart.normal)?.let { (bounds, alongNormal) ->
                chart.bounded(bounds, alongNormal).also { kept = around to it }
            }
        }
    }
    return BendHeld(middle.hessian.mid, middle.hessian.frobenius) { reach, tangent ->
        val reached = { moved: Moved, row: Int -> reach * moved.moves(middle, row, tangent) }
        val still = Moved(0.0, DoubleArray(2))
        boxed(boundedOver, doubleArrayOf(2 * reached(still, 0), 2 * reached(still, 1)), reached, along, side)
    }
}

/** The Hessian's spread over the least box (doubled from [around]) that holds every point the path can reach in it. */
private tailrec fun boxed(
    boundedOver: (DoubleArray) -> Chart?,
    around: DoubleArray,
    reached: (Moved, Int) -> Double,
    along: Double,
    side: Double,
): Double? {
    stillWanted()
    val bounded = around.takeIf { it[0].isFinite() && it[1].isFinite() }?.let(boundedOver) ?: return null
    val moved = bounded.moved(around[0], around[1], along, side) ?: return null
    val withinA = reached(moved, 0)
    val withinB = reached(moved, 1)
    return when {
        !withinA.isFinite() || !withinB.isFinite() -> null
        withinA <= around[0] && withinB <= around[1] -> bounded.moved(withinA, withinB, along, side)?.spread
        else -> {
            val next = widenedBox(around, withinA, withinB)
            if (next == null) null else boxed(boundedOver, next, reached, along, side)
        }
    }
}

private fun widenedBox(around: DoubleArray, withinA: Double, withinB: Double): DoubleArray? {
    val nextA = maxOf(around[0], 2 * withinA)
    val nextB = maxOf(around[1], 2 * withinB)
    val grew = nextA != around[0] || nextB != around[1]
    return if (nextA.isFinite() && nextB.isFinite() && grew) doubleArrayOf(nextA, nextB) else null
}

/**
 * Bounds on the third derivatives of this surface, and of their part along [normal], over [part]; null when [part]
 * leaves the surface or crosses a knot line where the surface is not twice smooth.
 */
private fun BSplineSurface.boundsOver(part: ParameterSpan, normal: Vec3): Pair<SpanPatch.Bounds, SpanPatch.Bounds>? {
    val all = spans
    val low = spanIndexAt(Vec2(part.fromU, part.fromV))
    val high = spanIndexAt(Vec2(part.toU, part.toV))
    val smooth = smoothWithin(knotsU, degreeU, part.fromU, part.toU) && smoothWithin(knotsV, degreeV, part.fromV, part.toV)
    if (low == null || high == null || !smooth) return null
    val row = all.indexOfFirst { it.span.fromU != all[0].span.fromU }.let { if (it < 0) all.size else it }
    val pieces = (low / row..high / row).flatMap { s -> (low % row..high % row).map { t -> all[s * row + t] } }.map { patch ->
        val span = patch.span
        patch.within(
            ParameterSpan(
                maxOf(part.fromU, span.fromU),
                minOf(part.toU, span.toU),
                maxOf(part.fromV, span.fromV),
                minOf(part.toV, span.toV),
            ),
        )
    }
    val most = { of: List<SpanPatch.Bounds> ->
        SpanPatch.Bounds(
            of.first().middle,
            Array(Order.entries.size) { i ->
                DoubleArray(Order.entries.size) { j -> of.maxOf { it.of(i, j) } }
            },
        )
    }
    val paired = pieces.map {
        stillWanted()
        it.boundsAndAlong(Order.THIRD.ordinal, normal)
    }
    return most(paired.map { it.first }) to most(paired.map { it.second })
}

/** True when no knot strictly inside ([from], [to]) repeats so often that the surface's second derivatives jump there. */
private fun smoothWithin(knots: List<Double>, degree: Int, from: Double, to: Double): Boolean {
    val limit = degree - 2
    var prev = Double.NaN
    var count = 0
    for (k in knots) {
        if (k <= from) continue
        if (k >= to) break
        if (k == prev) {
            count++
        } else {
            prev = k
            count = 1
        }
        if (count > limit) return false
    }
    return true
}

/** The index in [spans] of the span holding [uv] (spans run along v within each u row), or null outside them. */
private fun BSplineSurface.spanIndexAt(uv: Vec2): Int? {
    if (!uv.isFinite) return null
    val all = spans
    var low = 0
    var high = all.lastIndex
    while (low <= high) {
        val middle = (low + high) ushr 1
        val span = all[middle].span
        val order = when {
            uv.x < span.fromU -> 1
            uv.x > span.toU -> -1
            uv.y < span.fromV -> 1
            uv.y > span.toV -> -1
            else -> 0
        }
        when {
            order == 0 -> return middle
            order > 0 -> high = middle - 1
            else -> low = middle + 1
        }
    }
    return null
}

/**
 * A surface's derivatives read in an orthonormal chart w of its tangent plane at a point (u − u₀ = [l] w): [first]
 * the unit sides, [second] the second derivatives along the chart's axes. Once [bounded] it also holds the most the
 * second ([secondMost]) and third ([thirdMost], [normalThird] along the normal) derivatives can be over a box.
 */
private class Chart(
    val first: List<Vec3>,
    val second: List<List<Vec3>>,
    private val l: Array<DoubleArray>,
    private val secondMost: Array<DoubleArray>? = null,
    private val thirdMost: Array<Array<DoubleArray>>? = null,
    private val normalThird: Array<Array<DoubleArray>>? = null,
) {
    val normal: Vec3 get() = first[0] cross first[1]

    /** This chart with the base's derivative bounds over a box ([bounds], [alongNormal]) read along its axes. */
    fun bounded(bounds: SpanPatch.Bounds, alongNormal: SpanPatch.Bounds): Chart {
        val third = { of: SpanPatch.Bounds ->
            Array(2) { i -> Array(2) { j -> DoubleArray(2) { k -> most3(of, i, j, k) } } }
        }
        val seconds = Array(2) { i -> DoubleArray(2) { j -> most2(bounds, i, j) } }
        return Chart(first, second, l, seconds, third(bounds), third(alongNormal))
    }

    private fun most2(of: SpanPatch.Bounds, i: Int, j: Int): Double {
        val l0i = abs(l[0][i])
        val l1i = abs(l[1][i])
        val l0j = abs(l[0][j])
        val l1j = abs(l[1][j])
        val sum = l0i * l0j * of.of(2, 0) + (l0i * l1j + l1i * l0j) * of.of(1, 1) + l1i * l1j * of.of(0, 2)
        return sum * (1.0 + THREE_ROUNDINGS)
    }

    private fun most3(of: SpanPatch.Bounds, i: Int, j: Int, k: Int): Double {
        val l0i = abs(l[0][i])
        val l1i = abs(l[1][i])
        val l0j = abs(l[0][j])
        val l1j = abs(l[1][j])
        val l0k = abs(l[0][k])
        val l1k = abs(l[1][k])
        val c30 = l0i * l0j * l0k * of.of(Order.THIRD.ordinal, 0)
        val c21 = (l0i * l0j * l1k + l0i * l1j * l0k + l1i * l0j * l0k) * of.of(2, 1)
        val c12 = (l0i * l1j * l1k + l1i * l0j * l1k + l1i * l1j * l0k) * of.of(1, 2)
        val c03 = l1i * l1j * l1k * of.of(0, Order.THIRD.ordinal)
        return (c30 + c21 + c12 + c03) * (1.0 + THREE_ROUNDINGS)
    }

    /** How far in u and in v a box of chart half-widths [withinA], [withinB] reaches. */
    fun reach(withinA: Double, withinB: Double): Pair<Double, Double> =
        (abs(l[0][0]) * withinA + abs(l[0][1]) * withinB) * (1.0 + ROUNDING) to
            (abs(l[1][0]) * withinA + abs(l[1][1]) * withinB) * (1.0 + ROUNDING)

    private fun sides(within: DoubleArray): List<NearVec> = (0..1).map { i ->
        NearVec(first[i], secondMost?.let { it[i][0] * within[0] + it[i][1] * within[1] } ?: 0.0)
    }

    private fun secondNear(i: Int, j: Int, within: DoubleArray): NearVec =
        NearVec(second[i][j], thirdMost?.let { it[i][j][0] * within[0] + it[i][j][1] * within[1] } ?: 0.0)

    /** The distance Hessian of the sheet [along] off the surface (seen from [side]) at the chart's point. */
    fun at(along: Double, side: Double): AtMiddle? {
        val none = DoubleArray(2)
        val sides = sides(none)
        val (su, sv) = sides
        val normal = (su cross sv).unit()
        val metricInverse = NearSquare(su dot su, su dot sv, su dot sv, sv dot sv).inverse()
        if (normal == null || metricInverse == null) return null
        val formed = { i: Int, j: Int -> secondNear(i, j, none) dot normal }
        val twisted = formed(0, 1)
        val turn = metricInverse * NearSquare(formed(0, 0), twisted, twisted, formed(1, 1)) * -1.0
        val carried = (NearSquare.IDENTITY + turn * along).inverse() ?: return null
        val seen = turn * carried * metricInverse
        var hessian = NearMatrix(Matrix3.ZERO, 0.0)
        for (i in 0..1) for (j in 0..1) hessian += sides[i].outer(sides[j]) * (seen[i, j] * side)
        val back = carried * metricInverse
        return AtMiddle(hessian, (0..1).map { row -> su * back[row, 0] + sv * back[row, 1] })
    }

    /**
     * How far the Hessian can move from the chart's point over a box of chart half-widths [withinA], [withinB], in the
     * centred (mean-value) form: the sum over each axis of the most its derivative can be in the box times the width.
     */
    fun moved(withinA: Double, withinB: Double, along: Double, side: Double): Moved? =
        MovedCalc(this, withinA, withinB, along, side).compute()

    internal fun sideNear(i: Int, withinA: Double, withinB: Double): NearVec =
        NearVec(first[i], secondMost?.let { it[i][0] * withinA + it[i][1] * withinB } ?: 0.0)

    internal fun secondNear(i: Int, j: Int, withinA: Double, withinB: Double): NearVec =
        NearVec(second[i][j], thirdMost?.let { it[i][j][0] * withinA + it[i][j][1] * withinB } ?: 0.0)

    internal val thirdBound: Array<Array<DoubleArray>> get() = checkNotNull(thirdMost)
    internal val normalThirdBound: Array<Array<DoubleArray>> get() = checkNotNull(normalThird)

    companion object {
        /** The chart at a point of a surface with these derivatives; null where the sides are (nearly) parallel. */
        fun of(curved: BSplineSurface.Curved): Chart? {
            val a = curved.du.length
            val unitU = curved.du / a
            val shared = curved.dv dot unitU
            val square = curved.dv - unitU * shared
            val b = square.length
            if (!(a > 0.0 && b > 0.0 && b > a * ROUNDING)) return null
            val l = arrayOf(doubleArrayOf(1.0 / a, -shared / (a * b)), doubleArrayOf(0.0, 1.0 / b))
            val byU = listOf(listOf(curved.duu, curved.duv), listOf(curved.duv, curved.dvv))
            val second = List(2) { i ->
                List(2) { j ->
                    (0..1).fold(Vec3.ZERO) { sum, x -> (0..1).fold(sum) { inner, y -> inner + byU[x][y] * (l[x][i] * l[y][j]) } }
                }
            }
            return Chart(listOf(unitU, square / b), second, l)
        }
    }
}

/** The distance Hessian at the chart's point and the rows that carry a step in space to a step in the chart. */
private class AtMiddle(val hessian: NearMatrix, private val rows: List<NearVec>) {
    fun along(row: Int, tangent: Vec3): Double = abs(rows[row].m dot tangent)

    fun rowLength(row: Int): Double = rows[row].m.length
}

/** How far the Hessian ([spread]) and the chart rows ([rowsMoved]) can move over a box. */
private class Moved(val spread: Double, val rowsMoved: DoubleArray) {
    /** How far along chart axis [row] a unit of path can go from [at] while its tangent stays within [PIECE_BEND]. */
    fun moves(at: AtMiddle, row: Int, tangent: Vec3): Double =
        (at.along(row, tangent) + at.rowLength(row) * PIECE_BEND + rowsMoved[row]) * (1.0 + ROUNDING)
}

/** A number known to lie within [r] of [m] (ball arithmetic, rounding included). */
private class Near(val m: Double, val r: Double) {
    operator fun plus(o: Near): Near = (m + o.m).let { Near(it, r + o.r + abs(it) * ROUNDING) }

    operator fun times(o: Near): Near = (m * o.m).let { Near(it, abs(m) * o.r + abs(o.m) * r + r * o.r + abs(it) * ROUNDING) }

    operator fun times(k: Double): Near = (m * k).let { Near(it, r * abs(k) + abs(it) * ROUNDING) }

    fun inverse(): Near? = abs(m).let { size ->
        if (r < size) (1.0 / m).let { Near(it, r / (size * (size - r)) + abs(it) * ROUNDING) } else null
    }
}

/** A vector known to lie within [r] of [m]. */
private class NearVec(val m: Vec3, val r: Double) {
    infix fun dot(o: NearVec): Near {
        val size = abs(m.x * o.m.x) + abs(m.y * o.m.y) + abs(m.z * o.m.z)
        return Near(m dot o.m, m.length * o.r + o.m.length * r + r * o.r + size * THREE_ROUNDINGS)
    }

    operator fun plus(o: NearVec): NearVec = (m + o.m).let { NearVec(it, r + o.r + it.length * ROUNDING) }

    operator fun times(k: Near): NearVec = (m * k.m).let { NearVec(it, m.length * k.r + abs(k.m) * r + r * k.r + it.length * ROUNDING) }

    infix fun cross(o: NearVec): NearVec =
        (m cross o.m).let { NearVec(it, m.length * o.r + o.m.length * r + r * o.r + m.length * o.m.length * THREE_ROUNDINGS) }

    fun unit(): NearVec? = m.length.let { size -> if (r < size) NearVec(m / size, 2 * r / size + ROUNDING) else null }

    fun outer(o: NearVec): NearMatrix =
        NearMatrix(Matrix3.outer(m, o.m), m.length * o.r + o.m.length * r + r * o.r + m.length * o.m.length * ROUNDING)
}

/** A 3×3 matrix known to lie within Frobenius distance [radius] of [mid]. */
private class NearMatrix(val mid: Matrix3, val radius: Double) {
    operator fun plus(o: NearMatrix): NearMatrix = (mid + o.mid).let { NearMatrix(it, radius + o.radius + it.frobenius * ROUNDING) }

    operator fun times(k: Near): NearMatrix = NearMatrix(
        mid * k.m,
        radius * abs(k.m) + mid.frobenius * k.r + radius * k.r + mid.frobenius * abs(k.m) * ROUNDING,
    )

    val frobenius: Double get() = mid.frobenius + radius
}

/** Mutable 3×3 ball-matrix accumulator for [Chart.moved], matching [NearMatrix] arithmetic without allocating per term. */
private class MovedCalc(
    private val chart: Chart,
    private val withinA: Double,
    private val withinB: Double,
    private val along: Double,
    private val side: Double,
) {
    private val s0 = chart.sideNear(0, withinA, withinB)
    private val s1 = chart.sideNear(1, withinA, withinB)
    private val d00 = chart.secondNear(0, 0, withinA, withinB)
    private val d01 = chart.secondNear(0, 1, withinA, withinB)
    private val d10 = chart.secondNear(1, 0, withinA, withinB)
    private val d11 = chart.secondNear(1, 1, withinA, withinB)
    private val accum = MatrixAccum()
    private val rowsMoved = DoubleArray(2)
    private lateinit var metricInverse: NearSquare
    private lateinit var form: NearSquare
    private lateinit var turn: NearSquare
    private lateinit var carried: NearSquare
    private lateinit var turnCarried: NearSquare
    private lateinit var back: NearSquare
    private lateinit var seen: NearSquare

    fun compute(): Moved? {
        val crossed = s0 cross s1
        val length = Near(crossed.m.length, crossed.r).inverse()
        val normal = crossed.unit()
        val inv = NearSquare(s0 dot s0, s0 dot s1, s1 dot s0, s1 dot s1).inverse()
        if (length == null || normal == null || inv == null) return null
        metricInverse = inv
        val normalBy0 = normalDeriv(d00, d10, normal, length)
        val normalBy1 = normalDeriv(d01, d11, normal, length)
        val metricBy0 = metricDeriv(d00, d10)
        val metricBy1 = metricDeriv(d01, d11)
        val formBy0 = formDeriv(0, normalBy0, normal.r)
        val formBy1 = formDeriv(1, normalBy1, normal.r)
        val middleNormal = chart.first[0] cross chart.first[1]
        form = NearSquare(
            formEntry(0, 0, middleNormal, formBy0.a, formBy1.a),
            formEntry(0, 1, middleNormal, formBy0.b, formBy1.b),
            formEntry(1, 0, middleNormal, formBy0.c, formBy1.c),
            formEntry(1, 1, middleNormal, formBy0.d, formBy1.d),
        )
        turn = metricInverse * form * -1.0
        carried = if (along == 0.0) NearSquare.IDENTITY else (NearSquare.IDENTITY + turn * along).inverse() ?: return null
        back = if (along == 0.0) metricInverse else carried * metricInverse
        turnCarried = if (along == 0.0) turn else turn * carried
        seen = turnCarried * metricInverse
        val spread0 = axisSpread(d00, d10, metricBy0, formBy0, withinA)
        val spread1 = axisSpread(d01, d11, metricBy1, formBy1, withinB)
        return Moved((spread0 + spread1) * (1.0 + ROUNDING), rowsMoved)
    }

    private fun normalDeriv(d0: NearVec, d1: NearVec, normal: NearVec, length: Near): NearVec {
        val by = (d0 cross s1) + (s0 cross d1)
        return (by + normal * ((normal dot by) * -1.0)) * length
    }

    private fun metricDeriv(d0: NearVec, d1: NearVec): NearSquare = NearSquare(
        (d0 dot s0) + (s0 dot d0),
        (d0 dot s1) + (s0 dot d1),
        (d1 dot s0) + (s1 dot d0),
        (d1 dot s1) + (s1 dot d1),
    )

    private fun formDeriv(k: Int, normalBy: NearVec, normalR: Double): NearSquare {
        val most = chart.thirdBound
        val alongNormal = chart.normalThirdBound
        return NearSquare(
            Near(0.0, alongNormal[0][0][k] + most[0][0][k] * normalR) + (d00 dot normalBy),
            Near(0.0, alongNormal[0][1][k] + most[0][1][k] * normalR) + (d01 dot normalBy),
            Near(0.0, alongNormal[1][0][k] + most[1][0][k] * normalR) + (d10 dot normalBy),
            Near(0.0, alongNormal[1][1][k] + most[1][1][k] * normalR) + (d11 dot normalBy),
        )
    }

    private fun formEntry(i: Int, j: Int, middleNormal: Vec3, by0: Near, by1: Near): Near =
        Near(chart.second[i][j] dot middleNormal, (abs(by0.m) + by0.r) * withinA + (abs(by1.m) + by1.r) * withinB)

    private fun axisSpread(d0: NearVec, d1: NearVec, metricBy: NearSquare, formBy: NearSquare, width: Double): Double {
        val inverseBy = metricInverse * metricBy * metricInverse * -1.0
        val turnBy = (inverseBy * form + metricInverse * formBy) * -1.0
        val seenBy: NearSquare
        val backBy: NearSquare
        if (along == 0.0) {
            seenBy = turnBy * metricInverse + turn * inverseBy
            backBy = inverseBy
        } else {
            val carriedBy = carried * (turnBy * along) * carried * -1.0
            seenBy = turnBy * back + turn * carriedBy * metricInverse + turnCarried * inverseBy
            backBy = carriedBy * metricInverse + carried * inverseBy
        }
        accum.clear()
        accum.addOuterScaled(s0, s0, seenBy.a * side)
        accum.addPairOuterScaled(d0, s0, s0, d0, seen.a * side)
        accum.addOuterScaled(s0, s1, seenBy.b * side)
        accum.addPairOuterScaled(d0, s1, s0, d1, seen.b * side)
        accum.addOuterScaled(s1, s0, seenBy.c * side)
        accum.addPairOuterScaled(d1, s0, s1, d0, seen.c * side)
        accum.addOuterScaled(s1, s1, seenBy.d * side)
        accum.addPairOuterScaled(d1, s1, s1, d1, seen.d * side)
        val row0 = s0 * backBy.a + s1 * backBy.b + d0 * back.a + d1 * back.b
        val row1 = s0 * backBy.c + s1 * backBy.d + d0 * back.c + d1 * back.d
        rowsMoved[0] += (row0.m.length + row0.r) * width
        rowsMoved[1] += (row1.m.length + row1.r) * width
        return accum.frobenius() * width
    }
}

private class MatrixAccum {
    private var m00 = 0.0
    private var m01 = 0.0
    private var m02 = 0.0
    private var m10 = 0.0
    private var m11 = 0.0
    private var m12 = 0.0
    private var m20 = 0.0
    private var m21 = 0.0
    private var m22 = 0.0
    private var radius = 0.0

    fun clear() {
        m00 = 0.0
        m01 = 0.0
        m02 = 0.0
        m10 = 0.0
        m11 = 0.0
        m12 = 0.0
        m20 = 0.0
        m21 = 0.0
        m22 = 0.0
        radius = 0.0
    }

    fun addOuterScaled(u: NearVec, v: NearVec, k: Near) {
        val ul = u.m.length
        val vl = v.m.length
        val or = ul * v.r + vl * u.r + u.r * v.r + ul * vl * ROUNDING
        val u00 = u.m.x * v.m.x
        val u01 = u.m.x * v.m.y
        val u02 = u.m.x * v.m.z
        val u10 = u.m.y * v.m.x
        val u11 = u.m.y * v.m.y
        val u12 = u.m.y * v.m.z
        val u20 = u.m.z * v.m.x
        val u21 = u.m.z * v.m.y
        val u22 = u.m.z * v.m.z
        val ofrob = sqrt((u00 * u00 + u01 * u01 + u02 * u02) + (u10 * u10 + u11 * u11 + u12 * u12) + (u20 * u20 + u21 * u21 + u22 * u22))
        val km = k.m
        val akm = abs(km)
        m00 += u00 * km
        m01 += u01 * km
        m02 += u02 * km
        m10 += u10 * km
        m11 += u11 * km
        m12 += u12 * km
        m20 += u20 * km
        m21 += u21 * km
        m22 += u22 * km
        radius += or * akm + ofrob * k.r + or * k.r + ofrob * akm * ROUNDING + midFrob() * ROUNDING
    }

    fun addPairOuterScaled(u1: NearVec, v1: NearVec, u2: NearVec, v2: NearVec, k: Near) {
        val l1 = u1.m.length
        val lv1 = v1.m.length
        val r1 = l1 * v1.r + lv1 * u1.r + u1.r * v1.r + l1 * lv1 * ROUNDING
        val l2 = u2.m.length
        val lv2 = v2.m.length
        val r2 = l2 * v2.r + lv2 * u2.r + u2.r * v2.r + l2 * lv2 * ROUNDING
        val s00 = u1.m.x * v1.m.x + u2.m.x * v2.m.x
        val s01 = u1.m.x * v1.m.y + u2.m.x * v2.m.y
        val s02 = u1.m.x * v1.m.z + u2.m.x * v2.m.z
        val s10 = u1.m.y * v1.m.x + u2.m.y * v2.m.x
        val s11 = u1.m.y * v1.m.y + u2.m.y * v2.m.y
        val s12 = u1.m.y * v1.m.z + u2.m.y * v2.m.z
        val s20 = u1.m.z * v1.m.x + u2.m.z * v2.m.x
        val s21 = u1.m.z * v1.m.y + u2.m.z * v2.m.y
        val s22 = u1.m.z * v1.m.z + u2.m.z * v2.m.z
        val sfrob = sqrt((s00 * s00 + s01 * s01 + s02 * s02) + (s10 * s10 + s11 * s11 + s12 * s12) + (s20 * s20 + s21 * s21 + s22 * s22))
        val sr = r1 + r2 + sfrob * ROUNDING
        val km = k.m
        val akm = abs(km)
        m00 += s00 * km
        m01 += s01 * km
        m02 += s02 * km
        m10 += s10 * km
        m11 += s11 * km
        m12 += s12 * km
        m20 += s20 * km
        m21 += s21 * km
        m22 += s22 * km
        radius += sr * akm + sfrob * k.r + sr * k.r + sfrob * akm * ROUNDING + midFrob() * ROUNDING
    }

    fun frobenius(): Double = midFrob() + radius

    private fun midFrob(): Double =
        sqrt((m00 * m00 + m01 * m01 + m02 * m02) + (m10 * m10 + m11 * m11 + m12 * m12) + (m20 * m20 + m21 * m21 + m22 * m22))
}

/** A 2×2 matrix of [Near] entries, row by row. */
private class NearSquare(val a: Near, val b: Near, val c: Near, val d: Near) {
    operator fun times(o: NearSquare): NearSquare = NearSquare(a * o.a + b * o.c, a * o.b + b * o.d, c * o.a + d * o.c, c * o.b + d * o.d)

    operator fun times(k: Double): NearSquare = NearSquare(a * k, b * k, c * k, d * k)

    operator fun plus(o: NearSquare): NearSquare = NearSquare(a + o.a, b + o.b, c + o.c, d + o.d)

    operator fun get(row: Int, column: Int): Near = if (row == 0) (if (column == 0) a else b) else (if (column == 0) c else d)

    fun inverse(): NearSquare? = (a * d + b * c * -1.0).inverse()?.let { k -> NearSquare(d * k, b * k * -1.0, c * k * -1.0, a * k) }

    companion object {
        val IDENTITY = NearSquare(Near(1.0, 0.0), Near(0.0, 0.0), Near(0.0, 0.0), Near(1.0, 0.0))

        inline fun of(entry: (Int, Int) -> Near): NearSquare = NearSquare(entry(0, 0), entry(0, 1), entry(1, 0), entry(1, 1))
    }
}

private val Matrix3.frobenius: Double get() = sqrt((row0 dot row0) + (row1 dot row1) + (row2 dot row2))

/** A little over one: rounding met in the bound's own few operations. */
private val TOGETHER_ROUNDED = 1.0 + 64 * 1.0.ulp

/** The relative rounding of one ball operation, with room for the operation's own. */
private val ROUNDING = 4 * 1.0.ulp

/** The rounding of three operations in a row: a product of three factors, or a dot or cross product's sum of three terms. */
private val THREE_ROUNDINGS = 3 * ROUNDING

/** The orders of a surface's derivatives: the spread reads them up to the [THIRD]. */
private enum class Order { POINT, FIRST, SECOND, THIRD }
