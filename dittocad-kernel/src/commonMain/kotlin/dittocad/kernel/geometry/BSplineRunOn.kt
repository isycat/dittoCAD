package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.math.ulp

/*
 * A B-spline surface run on past its sides as its slope carried on: past a side the kernel takes a spline's surface to
 * be the lines along its slope across that side ([beyond]), and a face that comes to reach out there, as a file's round
 * once what it ran into is taken off, is given a surface whose own span holds it. Each run-on piece is straight along
 * the way across the side, one piece of the surface's degree that starts on the side with the slope it had there: the
 * surface inside its old span, and its parameters there, are as they were.
 */

/**
 * This surface run on past each side that one of [points] lies more than [within] past, at least as far as that point lies past
 * it; null where none does, or a side asked cannot be run on so: one not clamped, one a surface closes round, or a
 * rational one whose weights change across the side.
 */
fun BSplineSurface.ranOnTo(points: List<Vec3>, within: Double): BSplineSurface? {
    val reach = DoubleArray(Side.entries.size)
    points.filter { beyond(it) > within }.forEach { p -> reachedBy(p, within, reach) }
    if (reach.none { it > 0.0 && it.isFinite() }) return null
    return Side.entries.fold(this as BSplineSurface?) { surface, side ->
        val by = reach[side.ordinal]
        if (by > 0.0) surface?.let { ranOnAt(it, side, by) } else surface
    }
}

/** [surface] run on [by] of its parameters past [side] of its span. */
private fun ranOnAt(surface: BSplineSurface, side: Side, by: Double): BSplineSurface? = when (side) {
    Side.START_U -> surface.ranOnAtStartU(by)
    Side.END_U -> surface.ranOnAtEndU(by)
    Side.START_V -> surface.transposed().ranOnAtStartU(by)?.transposed()
    Side.END_V -> surface.transposed().ranOnAtEndU(by)?.transposed()
}

/**
 * How far, in its parameters, [p] lies out past each side of this surface's span it lies more than [within] past,
 * each kept in [reach] by the side's place where it is the furthest yet: past a side only where it lies out across
 * that side, not along it.
 */
private fun BSplineSurface.reachedBy(p: Vec3, within: Double, reach: DoubleArray) {
    val uv = parameters(p)
    val off = p - point(uv)
    val (su, sv) = derivatives(uv)
    val alongU = (off dot su) / (su dot su)
    val alongV = (off dot sv) / (sv dot sv)
    val lenU = su.length
    val lenV = sv.length
    if (periodU == null && uv.x <= spanU.start && -alongU * lenU > within) {
        reach[Side.START_U.ordinal] = maxOf(reach[Side.START_U.ordinal], -alongU)
    }
    if (periodU == null && uv.x >= spanU.endInclusive && alongU * lenU > within) {
        reach[Side.END_U.ordinal] = maxOf(reach[Side.END_U.ordinal], alongU)
    }
    if (periodV == null && uv.y <= spanV.start && -alongV * lenV > within) {
        reach[Side.START_V.ordinal] = maxOf(reach[Side.START_V.ordinal], -alongV)
    }
    if (periodV == null && uv.y >= spanV.endInclusive && alongV * lenV > within) {
        reach[Side.END_V.ordinal] = maxOf(reach[Side.END_V.ordinal], alongV)
    }
}

/** Whether u's knots are clamped at its start, its first [degreeU] + 1 one knot. */
private fun BSplineSurface.clampedAtStartU(): Boolean = knotsU.size > degreeU && knotsU[0] == knotsU[degreeU]

/** Whether u's knots are clamped at its end, its last [degreeU] + 1 one knot. */
private fun BSplineSurface.clampedAtEndU(): Boolean = knotsU.size > degreeU && knotsU[knotsU.size - degreeU - 1] == knotsU.last()

/** Whether the weights of rows [a] and [b] of the net are one: a rational surface runs straight across them where they are. */
private fun BSplineSurface.weighedAlike(a: Int, b: Int): Boolean = weights?.let { w -> w[a] == w[b] } ?: true

/**
 * This surface run on at least [asked] of its u past the end of its span: a piece whose rows of points lie along each column's
 * slope at the end, evenly, so the piece is straight across and leaves the end with the slope the surface had there.
 */
private fun BSplineSurface.ranOnAtEndU(asked: Double): BSplineSurface? {
    val n = net.size - 1
    val p = degreeU
    if (n < 1 || !clampedAtEndU() || !weighedAlike(n, n - 1)) return null
    val end = knotsU.last()
    val span = end - knotsU[n]
    val length = runLength(asked, span, n, n - 1)
    val rate = p / span
    val slopes = net[n].indices.map { j -> (net[n][j] - net[n - 1][j]) * rate }
    val rows = (1..p).map { k -> net[n].indices.map { j -> net[n][j] + slopes[j] * (length * k / p) } }
    return BSplineSurface(
        degreeU,
        degreeV,
        knotsU.dropLast(1) + List(p + 1) { end + length },
        knotsV,
        net + rows,
        weights?.let { w -> w + List(p) { w[n] } },
    )
}

/** This surface run on at least [asked] of its u before the start of its span, as [ranOnAtEndU] runs it on past its end. */
private fun BSplineSurface.ranOnAtStartU(asked: Double): BSplineSurface? {
    val p = degreeU
    if (net.size < 2 || !clampedAtStartU() || !weighedAlike(0, 1)) return null
    val start = knotsU.first()
    val span = knotsU[p + 1] - start
    val length = runLength(asked, span, 0, 1)
    val rate = p / span
    val slopes = net[0].indices.map { j -> (net[1][j] - net[0][j]) * rate }
    val rows = (p downTo 1).map { k -> net[0].indices.map { j -> net[0][j] - slopes[j] * (length * k / p) } }
    return BSplineSurface(
        degreeU,
        degreeV,
        List(p + 1) { start - length } + knotsU.drop(1),
        knotsV,
        rows + net,
        weights?.let { w -> List(p) { w[0] } + w },
    )
}

// A second difference of rounded controls can err by two ulps, magnified by p(p-1) / h² on a strip of relative width h.
private fun BSplineSurface.runLength(asked: Double, span: Double, end: Int, beside: Int): Double {
    if (degreeU == 1 || asked >= span) return asked
    val scale = net[end].indices.maxOf { j -> net[end][j].length + degreeU * net[end][j].distanceTo(net[beside][j]) }
    val share = sqrt(2 * scale.ulp * degreeU * (degreeU - 1) / Tolerance.DEFAULT.linear)
    return maxOf(asked, minOf(1.0, share) * span)
}
