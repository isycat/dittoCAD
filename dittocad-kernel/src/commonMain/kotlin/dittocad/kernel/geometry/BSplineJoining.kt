package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/*
 * Joining B-spline surfaces end to end: a file may write one wall that closes on itself, as a revolved B-spline's, in
 * pieces, each a surface of its own. Where the last row of one piece's net is the first of the next, the two are one
 * surface over their parameters laid end to end, the knot where they meet written as often as the degree (Piegl &
 * Tiller, The NURBS Book, section 5.3, run backwards).
 */

/** This surface with u running the other way: the same points, its normal the other way. */
fun BSplineSurface.reversedU(): BSplineSurface = BSplineSurface(
    degreeU,
    degreeV,
    knotsU.reversed().map { knotsU.first() + knotsU.last() - it },
    knotsV,
    net.reversed(),
    weights?.reversed(),
)

/** This surface with v running the other way: the same points, its normal the other way. */
fun BSplineSurface.reversedV(): BSplineSurface = BSplineSurface(
    degreeU,
    degreeV,
    knotsU,
    knotsV.reversed().map { knotsV.first() + knotsV.last() - it },
    net.map { it.reversed() },
    weights?.map { it.reversed() },
)

/**
 * One way a surface may be laid: u and v [swapped] or not, then u run back or not, then v run back or not; each swap
 * or run back turns its normal once.
 */
internal class Laying private constructor(private val swapped: Boolean, private val backU: Boolean, private val backV: Boolean) {
    /** Whether a surface laid so faces the other way. */
    val turns: Boolean get() = swapped xor backU xor backV

    /** [surface] laid so. */
    fun of(surface: BSplineSurface): BSplineSurface {
        JoiningWork.laid++
        val turned = if (swapped) surface.transposed() else surface
        val alongU = if (backU) turned.reversedU() else turned
        return if (backV) alongU.reversedV() else alongU
    }

    /**
     * Whether [surface] laid so has the degrees of [next] laid as [nextLaying] and its last row along u lies on their
     * first row within [tolerance], point by point: what [followedBy] asks first, asked of the nets as they are,
     * without laying either.
     */
    fun meets(surface: BSplineSurface, nextLaying: Laying, next: BSplineSurface, tolerance: Tolerance): Boolean {
        if (degreeU(surface) != nextLaying.degreeU(next) || degreeV(surface) != nextLaying.degreeV(next)) return false
        val size = rowSize(surface)
        if (nextLaying.rowSize(next) != size) return false
        return (0 until size).none { j ->
            rowPoint(surface, last = true, j).distanceTo(nextLaying.rowPoint(next, last = false, j)) >
                tolerance.linear
        }
    }

    private fun degreeU(surface: BSplineSurface): Int = if (swapped) surface.degreeV else surface.degreeU

    private fun degreeV(surface: BSplineSurface): Int = if (swapped) surface.degreeU else surface.degreeV

    private fun rowSize(surface: BSplineSurface): Int = if (swapped) surface.net.size else surface.net.first().size

    /** Point [j] of the first or [last] row along u of [surface] laid so. */
    private fun rowPoint(surface: BSplineSurface, last: Boolean, j: Int): Vec3 {
        val rows = if (swapped) surface.net.first().size else surface.net.size
        val row = if (last != backU) rows - 1 else 0
        val across = if (backV) rowSize(surface) - 1 - j else j
        return if (swapped) surface.net[across][row] else surface.net[row][across]
    }

    companion object {
        /** Every way, in the order they are tried: as written, run back along u, along v, both; then the same swapped. */
        val ALL: List<Laying> = listOf(false, true).flatMap { swapped ->
            listOf(false to false, true to false, false to true, true to true).map { (u, v) -> Laying(swapped, u, v) }
        }
    }
}

/** The surfaces laid while joining B-spline pieces ([Laying.of]): work, counted and never timed. */
internal object JoiningWork {
    @kotlin.concurrent.Volatile
    var laid = 0L
}

/**
 * This surface with [next] laid on after its last row along u, as one surface; null where [next], as it is laid,
 * does not start along u from this surface's last row, has another degree along u, or runs along v by other knots
 * than this surface does over its span. Both are clamped.
 */
internal fun BSplineSurface.followedBy(next: BSplineSurface, tolerance: Tolerance): BSplineSurface? {
    if (next.degreeU != degreeU || next.degreeV != degreeV || next.net.first().size != net.last().size) return null
    if (net.last().indices.any { net.last()[it].distanceTo(next.net.first()[it]) > tolerance.linear }) return null
    // Along v the next piece runs by the same knots, scaled to this one's span.
    val (from, to) = knotsV.first() to knotsV.last()
    val (nextFrom, nextTo) = next.knotsV.first() to next.knotsV.last()
    val scaled = next.knotsV.map { from + (it - nextFrom) / (nextTo - nextFrom) * (to - from) }
    if (scaled.indices.any { abs(scaled[it] - knotsV[it]) > KNOT_MATCH * (to - from) }) return null
    val ratio = joinedWeights(next) ?: return null
    val end = knotsU.last()
    val shift = end - next.knotsU.first()
    val knots = knotsU.dropLast(1) + next.knotsU.drop(degreeU + 1).map { it + shift }
    val points = net + next.net.drop(1)
    val weighted = if (weights == null && next.weights == null) {
        null
    } else {
        val own = weights ?: net.map { row -> row.map { 1.0 } }
        val theirs = next.weights ?: next.net.map { row -> row.map { 1.0 } }
        own + theirs.drop(1).map { row -> row.map { it * ratio } }
    }
    return BSplineSurface(degreeU, degreeV, knots, knotsV, points, weighted)
}

/**
 * How much [next]'s weights are scaled to meet this surface's on the row they share: one number, as scaling a rational
 * surface's weights all alike leaves its points; null where the row's weights are not in one proportion.
 */
private fun BSplineSurface.joinedWeights(next: BSplineSurface): Double? {
    val own = weights?.last() ?: List(net.last().size) { 1.0 }
    val theirs = next.weights?.first() ?: List(next.net.first().size) { 1.0 }
    val ratio = own.first() / theirs.first()
    return ratio.takeIf { own.indices.all { abs(own[it] / theirs[it] - ratio) <= WEIGHT_MATCH * ratio } }
}

/**
 * Whether the surface carries on smoothly across u = [at], where it may have a crease: from before and after, the
 * same normal and the same bend across, at a spread of points along v. Pieces of one wall meet so; walls that only
 * touch, as a flat beside a round, bend apart. With [after] the surface carries on at u = [after] past [at], as where
 * a closed surface's last row is its first.
 */
internal fun BSplineSurface.smoothAcross(at: Double, tolerance: Tolerance, after: Double = at, bends: Boolean = true): Boolean =
    (0..SAMPLES).all { i ->
        val v = knotsV.first() + (knotsV.last() - knotsV.first()) * i / SAMPLES
        val before = curved(Vec2(at, v), beforeU = true)
        val past = curved(Vec2(after, v))
        val (n1, n2) = listOf(before, past).map { it.du cross it.dv }
        val scale = sqrt((before.du dot before.du) * (before.dv dot before.dv))
        // Where the net closes to a point the derivatives cross to nothing: there is nothing to compare.
        if (n1.length <= CLOSED_SHARE * scale || n2.length <= CLOSED_SHARE * (past.du.length * past.dv.length)) return@all true
        val normal = n1.normalized()
        if ((normal cross n2.normalized()).length > SMOOTH || (normal dot n2) <= 0.0) return@all false
        if (!bends) return@all true
        val (k1, k2) = acrossBend(before, normal) to acrossBend(past, normal)
        abs(k1 - k2) <= BEND_MATCH * maxOf(abs(k1), abs(k2)) + 1.0 / (BEND_REACH * maxOf(hull.size.length, tolerance.linear))
    }

/**
 * The knots inside its span along u where the surface may turn a corner: written as often as its degree, where its
 * pieces need only meet, and where they do not carry on with one normal. A rational circle's knots are written so
 * and turn no corner, and a curve where another surface meets it runs on across them. Where it closes on itself in u
 * and turns a corner at its seam, every such knot, as its pieces are then parted there; and where a side of its net
 * closes to a point, as a dome's pole, every such knot too: a curve is not followed round a pole, but piece by piece.
 */
internal fun BSplineSurface.turnsAlongU(): List<Double> {
    val written = knotsU.distinct().drop(1).dropLast(1).filter { k -> knotsU.count { it == k } >= degreeU }
    val seamTurns = periodU != null && !smoothAcross(knotsU.last(), Tolerance.DEFAULT, after = knotsU.first(), bends = false)
    val pole = listOf(net.first(), net.last(), net.map { it.first() }, net.map { it.last() })
        .any { side -> side.all { it.distanceTo(side.first()) <= Tolerance.DEFAULT.linear } }
    return if (seamTurns || pole) written else written.filter { !smoothAcross(it, Tolerance.DEFAULT, bends = false) }
}

/** How sharply the surface bends at [at] along the way across its row, square to dv on the surface. */
private fun acrossBend(at: BSplineSurface.Curved, normal: Vec3): Double {
    val way = normal cross at.dv
    // The way across in parts of du and dv: by the metric's inverse.
    val (e, f, g) = Triple(at.du dot at.du, at.du dot at.dv, at.dv dot at.dv)
    val (p, q) = (way dot at.du) to (way dot at.dv)
    val det = e * g - f * f
    val a = (p * g - q * f) / det
    val b = (q * e - p * f) / det
    val first = a * a * e + 2 * a * b * f + b * b * g
    val second = a * a * (at.duu dot normal) + 2 * a * b * (at.duv dot normal) + b * b * (at.dvv dot normal)
    return second / first
}

/** Points along v where a joint is compared, less one. */
private const val SAMPLES = 8

/** The angle, in radians, two pieces' normals may differ by on the row they share and still be one wall. */
private const val SMOOTH = 1e-5

/** The share two pieces' bends across may differ by and still be one wall. */
private const val BEND_MATCH = 1e-3

/** A bend under one over this many times a surface's size is no bend: the flat it is. */
private const val BEND_REACH = 1e6

/** The share of their lengths derivatives cross to under which the net closes to a point. */
private const val CLOSED_SHARE = 1e-9

/** The share of the span knots may differ by and still be the same knots. */
private const val KNOT_MATCH = 1e-9

/** The share weights may differ in proportion by and still be in one. */
private const val WEIGHT_MATCH = 1e-9

/**
 * This surface run on [reach] further past each border: every line of it across that border, along u or v, goes on
 * straight the way it leaves the border, the surface carrying on smoothly; an extruded B-spline wall's straight lines
 * go on along themselves, the same surface over more of them. A face on it stays where it is; a face beside it moved
 * past where the file ended it still meets it, as it meets a plane or a cylinder there. Itself where no border is so:
 * a border that closes round on itself, or where the lines close to a point.
 */
fun BSplineSurface.runOnPastBorders(reach: Double, tolerance: Tolerance): BSplineSurface {
    runOnKnown?.takeIf { it.first == reach to tolerance }?.let { return it.second }
    val run = onPast(reach, tolerance).transposed().onPast(reach, tolerance).transposed()
    return (if (run == this) this else run.also { it.ranOnFrom = ranOnFrom ?: this }).also { runOnKnown = (reach to tolerance) to it }
}

/** This surface run on past both ends of u, each line along u straight on the way it leaves. */
private fun BSplineSurface.onPast(reach: Double, tolerance: Tolerance): BSplineSurface {
    if (periodU != null || !openAlongU(tolerance)) return this
    val clamped = clamped()
    val after = clamped.followedBy(clamped.runOn(reach), tolerance) ?: return this
    val reversed = after.reversedU()
    val before = reversed.runOn(reach)
    val run = reversed.followedBy(before, tolerance)?.reversedU() ?: return this
    // The piece laid on before the first row would put every parameter of the file's own surface off by its span: a
    // point on it keeps the parameters it had, as curves traced on the file's surface carry them.
    val shift = before.knotsU.last() - before.knotsU.first()
    return run.copy(knotsU = run.knotsU.map { it - shift })
}

/**
 * This surface run on a quarter turn round past each border that lies straight along [wall]'s axis, at the wall's radius
 * and leaving the border the way the surface does: a wall that only follows the cylinder closely stays the file's own
 * surface where it was, and carries on round where [runOnPastBorders] leaves it straight. Null where it has no such border.
 */
internal fun BSplineSurface.runOnRound(wall: Cylinder, tolerance: Tolerance): BSplineSurface? =
    roundAlongU(wall, tolerance) ?: transposed().roundAlongU(wall, tolerance)?.transposed()

/** This surface run on round past both ends of u ([runOnRound]), or null where a border there does not lie along the axis. */
private fun BSplineSurface.roundAlongU(wall: Cylinder, tolerance: Tolerance): BSplineSurface? {
    if (periodU != null) return null
    val clamped = clamped()
    val span = clamped.knotsU.last() - clamped.knotsU.first()
    // The piece laid on before the first row spans as much as the surface: a point keeps the parameters it had.
    return clamped.followedRound(wall, span, tolerance)?.reversedU()?.followedRound(wall, span, tolerance)?.reversedU()
        ?.let { run -> run.copy(knotsU = run.knotsU.map { it - span }) }
}

/** This surface with a quarter turn at [wall]'s radius laid on after its last row along u, over [span] of u. */
private fun BSplineSurface.followedRound(wall: Cylinder, span: Double, tolerance: Tolerance): BSplineSurface? =
    roundPiece(wall, span, tolerance)?.let { followedBy(it, tolerance) }

/** The quarter turn at [wall]'s radius on from this surface's last row along u, over [span]; null off the axis's way. */
private fun BSplineSurface.roundPiece(wall: Cylinder, span: Double, tolerance: Tolerance): BSplineSurface? {
    val (last, before) = net.last() to net[net.size - 2]
    val axis = wall.frame.z
    val from = last.first()
    if (last.any { ((it - from) cross axis).length > tolerance.linear }) return null
    val leg = (from - before.first()).let { it - axis * (it dot axis) }
    if (leg.length <= tolerance.linear) return null
    val way = leg.normalized()
    val out = (axis cross way).let { side -> if ((side dot (from - wall.frame.origin)) < 0.0) -side else side }
    val arc = conicArc(from - out * wall.radius, out * wall.radius, way * wall.radius, 0.0, PI / 2)
    return BSplineSurface(
        arc.degree,
        degreeV,
        arc.knots.map { it / arc.knots.last() * span },
        knotsV,
        arc.points.map { at -> last.map { it + (at - from) } },
        arc.weights?.map { weight -> last.indices.map { j -> weight * (weights?.last()?.get(j) ?: 1.0) } },
    )
}

/** Whether each line of the net along u ends apart from where it starts, none closing to a point. */
private fun BSplineSurface.openAlongU(tolerance: Tolerance): Boolean = net.first().indices.all { j ->
    net.first()[j].distanceTo(net.last()[j]) > tolerance.linear
}

/**
 * A piece that carries on from this surface's last row along u, each line straight on the way it leaves that row: by
 * its slope there, the same share of it for every line, so that the row's shape carries on as it was going, a circle
 * narrowing as a cone does. A line whose last two points are one carries on along its whole length's way.
 */
private fun BSplineSurface.runOn(reach: Double): BSplineSurface {
    val (last, before) = net.last() to net[net.size - 2]
    // The slope of a rational line at its end is its last leg times the ratio of its last two weights.
    val legs = last.indices.map { j -> (last[j] - before[j]) * (weights?.let { it[it.size - 2][j] / it.last()[j] } ?: 1.0) }
    val longest = legs.maxOf { it.length }
    val ways = last.indices.map { j ->
        if (legs[j].length > 0.0) legs[j] / longest else (last[j] - net.first()[j]).normalized()
    }
    val span = (knotsU.last() - knotsU.first()) * reach / maxOf(net.first().indices.maxOf { net.first()[it].distanceTo(last[it]) }, reach)
    // Laid in pieces each about as long as the surface's last, so the spread of points its bends and searches are read
    // at lies no sparser on it than on the surface: one long piece would have each point of the spread stand for the
    // surface far about it, and every search near it would go as finely as the sharpest bend that far round.
    val pieces = ceil(reach / (longest * degreeU)).toInt().coerceIn(1, RUN_PIECES)
    val rows = (0..degreeU * pieces).map { k -> last.indices.map { j -> last[j] + ways[j] * (reach * k / (degreeU * pieces)) } }
    val joints = (1 until pieces).flatMap { piece -> List(degreeU) { span * piece / pieces } }
    return BSplineSurface(
        degreeU,
        degreeV,
        List(degreeU + 1) { 0.0 } + joints + List(degreeU + 1) { span },
        knotsV,
        rows,
        weights?.let { w -> List(rows.size) { w.last() } },
    )
}

/** How many pieces at most a wall runs on in. */
private const val RUN_PIECES = 64
