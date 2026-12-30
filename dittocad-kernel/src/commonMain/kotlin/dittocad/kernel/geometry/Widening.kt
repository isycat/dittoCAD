package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A border of a B-spline surface: where its parameter along u, or else along v, ends, or else starts. */
internal class Border(val alongU: Boolean, val atEnd: Boolean)

/**
 * A fillet a file fitted a B-spline surface to, widened past one of its rails as the ball that rolled it goes on: the
 * same surface over its own span, point for point, with one more piece beyond [border] that carries each section on
 * [reach] further round its arc of [radius], the arc's centre [side] times the radius along the surface's own normal
 * from the rail (1 or -1). A fitted surface runs on past its border straight, by its slope alone, and at a tenth of its
 * radius out lies a two-hundredth of it off the ball's; widened, the faces a fillet beside it rounded off can meet it
 * there again. The new piece joins at a knot written as often as the degree, so nothing of the old is changed.
 *
 * Null where the surface is rational, is not cubic across that border, its knots there are not written so that the
 * surface ends on its last row of points, or it has no slope across the border somewhere along it.
 */
internal fun BSplineSurface.widened(border: Border, radius: Double, side: Double, reach: Double): BSplineSurface? =
    if (reach > 0.0 && radius > 0.0 && plainAcross(border)) Widening(this, border, radius, side, reach).result() else null

/** Whether the surface is not rational, is cubic across [border] and ends there on its last row of points. */
private fun BSplineSurface.plainAcross(border: Border): Boolean {
    val across = if (border.alongU) degreeU else degreeV
    val knots = if (border.alongU) knotsU else knotsV
    val ending = if (border.atEnd) knots.takeLast(across + 1) else knots.take(across + 1)
    return weights == null && across == CUBIC && ending.distinct().size == 1
}

/** [surface] widened past [border] by [reach] round the ball of [radius] on [side] of it. */
internal class Widening(
    private val surface: BSplineSurface,
    private val border: Border,
    private val radius: Double,
    side: Double,
    private val reach: Double,
) {
    private val knots = if (border.alongU) surface.knotsU else surface.knotsV

    private val along = if (border.alongU) surface.degreeV else surface.degreeU

    private val alongKnots = if (border.alongU) surface.knotsV else surface.knotsU

    private val count = alongKnots.size - along - 1

    /**
     * Where along the rail each row of points is fitted: the middle of the knots its function spans, held within the
     * span: the middle of three equal knots, worked out, may fall a hair outside it, where no function is anything.
     */
    private val stations = (0 until count).map { j ->
        ((1..along).sumOf { alongKnots[j + it] } / along).coerceIn(alongKnots[along], alongKnots[count])
    }

    // In pieces short enough that a cubic lies on the arc as nearly as numbers tell: its miss falls with the sixth power of the turn.
    private val pieces = ceil(reach / radius / PIECE_TURN).toInt().coerceAtLeast(1)

    private val turn = reach / radius / pieces

    // Null at a station where the surface has no slope across the border, as where its net closes to a point: there it
    // has no way on, round an arc or otherwise.
    private val stationSections = (if (border.alongU) surface.spanU else surface.spanV).let { span ->
        val at = if (border.atEnd) span.endInclusive else span.start
        stations.map { station ->
            val uv = if (border.alongU) Vec2(at, station) else Vec2(station, at)
            val (du, dv) = surface.derivatives(uv)
            val slope = if (border.alongU) du else dv
            slope.takeIf { it.length > 0.0 }?.let {
                Section(
                    surface.point(uv),
                    surface.normal(uv) * side,
                    it.normalized() * (if (border.atEnd) 1.0 else -1.0),
                    it.length,
                    radius,
                )
            }
        }
    }

    private val sections by lazy { stationSections.filterNotNull() }

    fun result(): BSplineSurface? {
        if (null in stationSections) return null
        val net = netOf(rows() ?: return null)
        return if (border.alongU) {
            BSplineSurface(surface.degreeU, surface.degreeV, wider(), surface.knotsV, net)
        } else {
            BSplineSurface(surface.degreeU, surface.degreeV, surface.knotsU, wider(), net)
        }
    }

    /** The rows of points past the border, nearest first: three to a piece, each fitted through its arcs' points at the stations. */
    private fun rows(): List<List<Vec3>>? {
        val handle = radius * FOUR_THIRDS * tan(turn / QUARTER)
        val collocation = stations.map { station -> basisValues(along, alongKnots, count, station) }
        return (0 until pieces).flatMap { piece ->
            val arcs = sections.map { section ->
                val (start, end) = section.at(turn * piece) to section.at(turn * (piece + 1))
                listOf(start.first + start.second * handle, end.first - end.second * handle, end.first)
            }
            (0 until CUBIC).map { k -> solved(collocation, arcs.map { it[k] }) ?: return null }
        }
    }

    /** The knots across with the pieces' added, each as long in the parameter as the surface's own slope would take to go as far. */
    private fun wider(): List<Double> {
        val span = reach / pieces / sections.map { it.speed }.average()
        return if (border.atEnd) {
            knots.dropLast(CUBIC + 1) + (0 until pieces).flatMap { piece -> List(CUBIC) { knots.last() + span * piece } } +
                List(CUBIC + 1) { knots.last() + span * pieces }
        } else {
            List(CUBIC + 1) { knots.first() - span * pieces } +
                (pieces - 1 downTo 0).flatMap { piece -> List(CUBIC) { knots.first() - span * piece } } + knots.drop(CUBIC + 1)
        }
    }

    private fun netOf(rows: List<List<Vec3>>): List<List<Vec3>> {
        val ordered = if (border.atEnd) rows else rows.reversed()
        return when {
            border.alongU && border.atEnd -> surface.net + ordered
            border.alongU -> ordered + surface.net
            border.atEnd -> surface.net.mapIndexed { i, row -> row + ordered.map { it[i] } }
            else -> surface.net.mapIndexed { i, row -> ordered.map { it[i] } + row }
        }
    }
}

/**
 * A section of the ball of [radius] across the rail at [from]: its centre lies along [inward] from there, [out] is the
 * unit way past the rail, and [speed] the surface's own there.
 */
private class Section(from: Vec3, inward: Vec3, private val out: Vec3, val speed: Double, private val radius: Double) {
    private val centre = from + inward * radius

    private val spoke = (from - centre) / radius

    /** The point [turn] radians round the arc past the rail, and the unit way the arc runs there. */
    fun at(turn: Double): Pair<Vec3, Vec3> =
        (centre + (spoke * cos(turn) + out * sin(turn)) * radius) to (out * cos(turn) - spoke * sin(turn))
}

/** The values at [t] of the [count] B-spline functions of [degree] on [knots] (Cox and de Boor). */
private fun basisValues(degree: Int, knots: List<Double>, count: Int, t: Double): DoubleArray {
    val last = knots[count]
    var values = DoubleArray(knots.size - 1) { i ->
        val within = knots[i] <= t && t < knots[i + 1]
        // The span's end belongs to its last piece.
        val atEnd = t >= last && knots[i] < knots[i + 1] && knots[i + 1] == last
        if (within || atEnd) 1.0 else 0.0
    }
    for (p in 1..degree) {
        values = DoubleArray(knots.size - 1 - p) { i ->
            val left = (knots[i + p] - knots[i]).let { if (it > 0.0) (t - knots[i]) / it * values[i] else 0.0 }
            val right = (knots[i + p + 1] - knots[i + 1]).let { if (it > 0.0) (knots[i + p + 1] - t) / it * values[i + 1] else 0.0 }
            left + right
        }
    }
    return values
}

/** The points whose sums by each row of [matrix] are [wanted]: Gauss's elimination, the largest pivot first; null where there are none. */
private fun solved(matrix: List<DoubleArray>, wanted: List<Vec3>): List<Vec3>? {
    val n = wanted.size
    val a = Array(n) { matrix[it].copyOf() }
    val bx = DoubleArray(n) { wanted[it].x }
    val by = DoubleArray(n) { wanted[it].y }
    val bz = DoubleArray(n) { wanted[it].z }
    for (column in 0 until n) {
        val pivot = pivotRow(a, column, n)
        if (abs(a[pivot][column]) < SINGULAR) return null
        if (pivot != column) {
            swapRow(a, column, pivot)
            swapValue(bx, column, pivot)
            swapValue(by, column, pivot)
            swapValue(bz, column, pivot)
        }
        val pivotRow = a[column]
        val pivotVal = pivotRow[column]
        for (row in column + 1 until n) {
            val r = a[row]
            val factor = r[column] / pivotVal
            if (factor == 0.0) continue
            for (k in column until n) r[k] -= factor * pivotRow[k]
            bx[row] -= bx[column] * factor
            by[row] -= by[column] * factor
            bz[row] -= bz[column] * factor
        }
    }
    return backSubstitute(a, bx, by, bz)
}

private fun pivotRow(a: Array<DoubleArray>, column: Int, n: Int): Int {
    var pivot = column
    var best = abs(a[column][column])
    for (row in column + 1 until n) {
        val value = abs(a[row][column])
        if (value > best) {
            best = value
            pivot = row
        }
    }
    return pivot
}

private fun swapRow(a: Array<DoubleArray>, i: Int, j: Int) {
    val tmp = a[i]
    a[i] = a[j]
    a[j] = tmp
}

private fun swapValue(values: DoubleArray, i: Int, j: Int) {
    val tmp = values[i]
    values[i] = values[j]
    values[j] = tmp
}

private fun backSubstitute(a: Array<DoubleArray>, bx: DoubleArray, by: DoubleArray, bz: DoubleArray): List<Vec3> {
    val n = bx.size
    val fx = DoubleArray(n)
    val fy = DoubleArray(n)
    val fz = DoubleArray(n)
    for (row in n - 1 downTo 0) {
        val r = a[row]
        var sx = bx[row]
        var sy = by[row]
        var sz = bz[row]
        for (k in row + 1 until n) {
            val coeff = r[k]
            sx -= fx[k] * coeff
            sy -= fy[k] * coeff
            sz -= fz[k] * coeff
        }
        val diag = r[row]
        fx[row] = sx / diag
        fy[row] = sy / diag
        fz[row] = sz / diag
    }
    return List(n) { Vec3(fx[it], fy[it], fz[it]) }
}

private const val CUBIC = 3
private const val FOUR_THIRDS = 4.0 / 3.0
private const val QUARTER = 4.0
private const val SINGULAR = 1e-12

/** The most a piece of the widening turns round its arc, in radians: a cubic there misses the arc by less than a billionth of its radius. */
private const val PIECE_TURN = 0.125
