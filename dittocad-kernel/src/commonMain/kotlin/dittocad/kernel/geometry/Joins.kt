package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

/*
 * Where a B-spline's pieces meet: the knots a carried side is made finer at, and the joins of a moved face that its
 * offset kinks at.
 */

/**
 * The pieces of this surface along [side], each from one knot to the next, that draw its point at [t] along it: the one
 * [t] lies in, and both where it lies at a knot, within a rounding of it, as a corner written at a join of pieces does.
 */
internal fun BSplineSurface.piecesAt(side: Side, t: Double): List<Pair<Double, Double>> {
    val knots = sideKnots(side)
    return knots.atParameter(t, (knots.last() - knots.first()) * AT_KNOT)
}

private fun BSplineSurface.sideKnots(side: Side) = if (side == Side.START_U || side == Side.END_U) knotsV else knotsU

private fun List<Double>.atParameter(t: Double, near: Double): List<Pair<Double, Double>> {
    val knots = this
    var low = 0
    var high = knots.size
    while (low < high) {
        val middle = (low + high).ushr(1)
        if (t <= knots[middle] + near) high = middle else low = middle + 1
    }
    val start = maxOf(0, low - 1)
    var end = start
    while (end < knots.lastIndex && t >= knots[end] - near) end++
    return knots.subList(start, end + 1).distinct().zipWithNext()
}

/**
 * The pieces along [side] that draw the point at [t], one of [asked], the places along the side points are asked at in
 * order, and the points asked either side of it: a corner a rounding past a join of pieces lies in the piece past it,
 * which may hold nothing asked, and is drawn by the one before it too.
 */
internal fun BSplineSurface.piecesNear(side: Side, asked: List<Double>, t: Double): List<Pair<Double, Double>> =
    piecesNear(side, asked, listOf(t))

internal fun BSplineSurface.piecesNear(side: Side, asked: List<Double>, missed: List<Double>): List<Pair<Double, Double>> {
    val knots = sideKnots(side)
    val near = (knots.last() - knots.first()) * AT_KNOT
    val pieces = mutableSetOf<Pair<Double, Double>>()
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY

    fun visit(t: Double) {
        // Strictly inside the last run, no span beyond either end can contain this point.
        if (t > low && t < high) return
        val found = knots.atParameter(t, near)
        if (found.isNotEmpty()) {
            low = found.first().first + near
            high = found.last().second - near
            pieces.addAll(found)
        }
    }
    for (t in missed) {
        val i = asked.binarySearch(t)
        if (i > 0) visit(asked[i - 1])
        visit(t)
        if (i >= 0 && i < asked.lastIndex) visit(asked[i + 1])
    }
    return pieces.toList()
}

/** How near a knot, as a share of the span along a side, a point lies at it. */
private const val AT_KNOT = 1e-12

/**
 * Where [curve], over [from] to [to], crosses a line of this surface's parameters at a knot where the surface is no
 * more than once smooth (a knot written at least one less often than the degree, as a file joins a round's pieces where
 * its curvature changes): the surface's normal turns there at a rate that jumps, and the curve offset along it kinks.
 * Read at [samples] points and each crossing found by halving, to a rounding of the curve's parameters. With [kinked],
 * only the lines where the surface itself kinks, at a knot of the full degree. A curve that lay on the surface before
 * it was carried is read in the parameters it had then ([paramsOf]), which the carried surface keeps.
 */
internal fun BSplineSurface.breaksCrossed(
    curve: Curve,
    from: Double,
    to: Double,
    samples: Int,
    kinked: Boolean = false,
    paramsOf: (Vec3) -> Vec2 = ::parameters,
): List<Double> {
    val breaks = { degree: Int, knots: List<Double> ->
        val least = if (kinked) degree else degree - 1
        knots.distinct().filter { k -> k > knots.first() && k < knots.last() && knots.count { it == k } >= least }
    }
    val lines = listOf(Triple(breaks(degreeU, knotsU), Vec2::x, spanU), Triple(breaks(degreeV, knotsV), Vec2::y, spanV))
    if (lines.all { it.first.isEmpty() }) return emptyList()
    val ts = (0..samples).map { from + (to - from) * it / samples }
    val uvs = ts.map { paramsOf(curve.point(it)) }
    return lines.flatMap { (knots, read, span) ->
        val band = (span.endInclusive - span.start) * ON_LINE
        knots.flatMap { k ->
            // Each point's side of the line, none where it lies on it: a curve along the line, as a file's edge on it
            // wobbling a rounding either side, crosses it nowhere. A crossing has a point either side, at most one on it,
            // and not half the surface apart, as a closed surface's seam is crossed from its end to its start.
            val sides = uvs.map { uv -> (read(uv) - k).let { if (abs(it) <= band) 0.0 else sign(it) } }
            val off = sides.indices.filter { sides[it] != 0.0 }
            off.zipWithNext().filter { (i, j) ->
                sides[i] != sides[j] && j - i <= 2 && abs(read(uvs[i]) - read(uvs[j])) <= (span.endInclusive - span.start) * HALVED
            }.map { (i, j) ->
                generateSequence(ts[i] to ts[j]) { (a, b) ->
                    val middle = (a + b) * HALVED
                    if ((read(paramsOf(curve.point(middle))) - k) * sides[i] > 0.0) middle to b else a to middle
                }.take(CROSSING_HALVINGS).last().let { (a, b) -> (a + b) * HALVED }
            }
        }
    }.sorted()
}

/** How near a line of a surface's parameters, as a share of their span, a point lies on it. */
private const val ON_LINE = 1e-6

/** How many times a crossing of a knot line is halved: from one sample's share of a curve to a rounding of it. */
private const val CROSSING_HALVINGS = 48

private const val HALVED = 0.5
