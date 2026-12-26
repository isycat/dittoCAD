package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.CUBIC_DEGREE
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.controlsThrough
import dittocad.kernel.geometry.grevilleAbscissae
import dittocad.kernel.geometry.netsUpTo
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.acos
import kotlin.math.cbrt
import kotlin.math.ulp

/**
 * One edge of a hole to be filled smoothly: a curve over [span], its parameters the way round the hole, and the [normal]
 * of the face beyond it. Its ends lie [put] beside the curve's own, the whole of it going with them in proportion.
 */
internal class FillRim(
    private val curve: Curve,
    private val span: Pair<Double, Double>,
    private val put: Pair<Vec3, Vec3> = Vec3.ZERO to Vec3.ZERO,
    private val normal: (Vec3) -> Vec3,
) {
    private val range = span.second - span.first

    fun point(s: Double): Vec3 = curve.point(span.first + range * s) + put.first * (1 - s) + put.second * s

    fun slope(s: Double): Vec3 = curve.derivative(span.first + range * s) * range + put.second - put.first

    /** [way] laid in the plane the face beyond has at [s]. */
    fun level(way: Vec3, s: Double): Vec3 = normal(point(s)).normalized().let { way - it * (way dot it) }

    /** The start of this rim alone, a rim of no length. */
    fun startOnly() = FillRim(curve, span.first to span.first, put.first to put.first, normal)

    /** This rim taken to start at [start] and end at [end], where a file left it a little short of its corners. */
    fun between(start: Vec3, end: Vec3) =
        FillRim(curve, span, (start - curve.point(span.first)) to (end - curve.point(span.second)), normal)
}

/**
 * The surface that closes a hole of four corners or more smoothly into the faces round it, given its rims in their order
 * round it, anticlockwise seen from outside. It has four sides, parted at the four sharpest corners; where the hole turns
 * less, a side runs through from one rim into the next. Across each side it leaves as the face beyond comes in, and within
 * the sides are blended, as Coons's patch with Gregory's twists. A cubic B-spline is laid through that, its net made finer
 * until its sides lie within [fit] of the rims.
 */
internal class SmoothFill(given: List<FillRim>, private val fit: Double) {
    /** The rims, each two that follow one another meeting halfway between their ends, which a file leaves a little apart. */
    private val rims: List<FillRim> = given.indices.map { i ->
        val (before, after) = given[(i + given.size - 1) % given.size] to given[(i + 1) % given.size]
        given[i].between((before.point(1.0) + given[i].point(0.0)) / 2.0, (given[i].point(1.0) + after.point(0.0)) / 2.0)
    }

    /** One side: its rims run through in one go, each over as much of it as keeps the speed where two join; read [back] to front where asked. */
    private class Side(private val rims: List<FillRim>, private val back: Boolean) {
        private val ends: List<Double> = rims.zipWithNext().runningFold(1.0) { width, (one, next) ->
            width * next.slope(0.0).length / one.slope(1.0).length
        }.let { widths -> widths.runningFold(0.0, Double::plus).map { it / widths.sum() } }

        /** Where along the side two of its rims join. */
        val joins: List<Double> = ends.drop(1).dropLast(1).map { if (back) 1.0 - it else it }

        private fun <T> at(t: Double, read: (FillRim, Double, Double) -> T): T {
            val along = if (back) 1.0 - t else t
            val i = (0 until rims.lastIndex).firstOrNull { along <= ends[it + 1] } ?: rims.lastIndex
            val width = ends[i + 1] - ends[i]
            return read(rims[i], ((along - ends[i]) / width).coerceIn(0.0, 1.0), if (back) -width else width)
        }

        fun point(t: Double): Vec3 = at(t) { rim, s, _ -> rim.point(s) }

        fun slope(t: Double): Vec3 = at(t) { rim, s, width -> rim.slope(s) / width }

        fun level(way: Vec3, t: Double): Vec3 = at(t) { rim, s, _ -> rim.level(way, s) }
    }

    private val sides: List<Side> = if (rims.size < CORNERS) fanned() else parted()

    /** Three rims as the sides of a fan: its pole at the sharpest corner, a side with no length there. */
    private fun fanned(): List<Side> {
        val pole = rims.indices.maxBy { turnAt(it) }
        val round = rims.indices.map { rims[(pole + it) % rims.size] }
        return (listOf(round.last(), round.first().startOnly()) + round.dropLast(1)).mapIndexed { k, rim ->
            Side(
                listOf(rim),
                back =
                k >= CORNERS / 2,
            )
        }
    }

    /** How far the way round the hole turns at the start of the rim [i], in radians. */
    private fun turnAt(i: Int): Double {
        val (before, after) = rims[(i + rims.size - 1) % rims.size].slope(1.0) to rims[i].slope(0.0)
        return acos(((before dot after) / (before.length * after.length)).coerceIn(-1.0, 1.0))
    }

    private fun parted(): List<Side> {
        val turns = rims.indices.map { it to turnAt(it) }
        val corners = turns.sortedByDescending { it.second }.take(CORNERS).map { it.first }.sorted()
        return corners.zip(corners.drop(1) + (corners.first() + rims.size)).mapIndexed { k, (from, to) ->
            Side((from until to).map { rims[it % rims.size] }, back = k >= CORNERS / 2)
        }
    }

    // The sides at v = 0 and v = 1, both read the way u runs, and those at u = 0 and u = 1, read the way v runs.
    private val level = listOf(sides[0], sides[2])
    private val upright = listOf(sides[3], sides[1])

    /** How each side of [these] is crossed along it: as the [others] leave its two ends, in the plane of the face beyond it. */
    private fun crossing(these: List<Side>, others: List<Side>): List<(Double) -> Vec3> = these.mapIndexed { j, side ->
        val (start, end) = others.map { it.slope(j.toDouble()) };
        { t -> side.level(start * (1 - t) + end * t, t) }
    }

    private val up = crossing(level, upright)
    private val along = crossing(upright, level)

    // How each crossing changes along its side at the side's start and end.
    private val upChange = up.map { of -> ENDS.map { change(of, it) } }
    private val alongChange = along.map { of -> ENDS.map { change(of, it) } }

    /** The derivative of [of] at [end], of the second order, over the step that rounding and the order leave the least error at. */
    private fun change(of: (Double) -> Vec3, end: Double): Vec3 {
        val step = if (end == 0.0) cbrt(1.0.ulp) else -cbrt(1.0.ulp)
        val (near, far) = (of(end + step) - of(end)) to (of(end + step * 2) - of(end))
        return near * (2 / step) - far / (2 * step)
    }

    /** The blend of the four sides at ([u], [v]). */
    private fun point(u: Double, v: Double): Vec3 {
        val (hu, gu) = values(u) to slopes(u)
        val (hv, gv) = values(v) to slopes(v)
        val sum = ENDS.indices.map { i ->
            level[i].point(u) * hv[i] + up[i](u) * gv[i] + upright[i].point(v) * hu[i] + along[i](v) * gu[i]
        }.reduce(Vec3::plus)
        return ENDS.indices.fold(sum) { all, i ->
            ENDS.indices.fold(all) { left, j ->
                val (du, dv) = (if (i == 0) u else 1 - u) to (if (j == 0) v else 1 - v)
                val twist = if (du + dv == 0.0) Vec3.ZERO else (alongChange[i][j] * du + upChange[j][i] * dv) / (du + dv)
                left - (level[j].point(ENDS[i]) * (hu[i] * hv[j]) + along[i](ENDS[j]) * (gu[i] * hv[j])) -
                    (up[j](ENDS[i]) * (hu[i] * gv[j]) + twist * (gu[i] * gv[j]))
            }
        }
    }

    /** The surface, facing out; null where a net as fine as a smooth face of this size asks still leaves the rims. */
    val surface: BSplineSurface? by lazy {
        val size = rims.maxOf { it.point(0.0).distanceTo(it.point(1.0)) }
        netsUpTo(size, fit).firstNotNullOfOrNull { pieces ->
            laid(knots(level, pieces), knots(upright, pieces))?.takeIf(::keeps)
        }
    }

    /** The knots along [pair], two sides across from each other: [pieces] between any two joins, and at a join a corner may stay. */
    private fun knots(pair: List<Side>, pieces: Int): List<Double> {
        val joins = pair.flatMap { it.joins }
        val inner = (ENDS + joins).distinct().sorted().zipWithNext()
            .flatMap { (a, b) -> (0 until pieces).map { a + (b - a) * it / pieces } }.drop(1)
        return List(CUBIC_DEGREE + 1) { 0.0 } + inner.flatMap { t -> List(if (t in joins) CUBIC_DEGREE else 1) { t } } +
            List(CUBIC_DEGREE + 1) { 1.0 }
    }

    private fun laid(knotsU: List<Double>, knotsV: List<Double>): BSplineSurface? {
        val (us, vs) = grevilleAbscissae(knotsU, CUBIC_DEGREE) to grevilleAbscissae(knotsV, CUBIC_DEGREE)
        val rows = us.map { u -> vs.map { v -> point(u, v) } }
        val columns = controlsThrough(knotsU, us, rows) ?: return null
        val net = controlsThrough(knotsV, vs, vs.indices.map { j -> columns.map { it[j] } }) ?: return null
        return BSplineSurface(CUBIC_DEGREE, CUBIC_DEGREE, knotsU, knotsV, us.indices.map { i -> net.map { it[i] } })
    }

    /** Whether [made] keeps to the rims midway between the places it was laid through. */
    private fun keeps(made: BSplineSurface): Boolean {
        val between = { knots: List<Double> -> knots.distinct().zipWithNext().map { (a, b) -> (a + b) / 2 } }
        return ENDS.indices.all { i ->
            between(made.knotsU).all { u -> made.point(Vec2(u, ENDS[i])).distanceTo(level[i].point(u)) <= fit } &&
                between(made.knotsV).all { v -> made.point(Vec2(ENDS[i], v)).distanceTo(upright[i].point(v)) <= fit }
        }
    }

    private companion object {
        val ENDS = listOf(0.0, 1.0)

        // Two sides across from each other either way.
        val CORNERS = 2 * ENDS.size

        /** Hermite's cubics that are one at one end, level at both. */
        fun values(t: Double) = (t * t * (1 + 2 * (1 - t))).let { listOf(1 - it, it) }

        /** Hermite's cubics that are none at both ends, of slope one at one. */
        fun slopes(t: Double) = listOf(((t - 2) * t + 1) * t, (t - 1) * t * t)
    }
}
