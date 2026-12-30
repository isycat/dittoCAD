package dittocad.kernel.geometry

import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The bound taken for the bend within [reach] of [p] where it lies past one open side by more than that reach, [out]:
 * no point of the surface lies that near, only the surface carried straight on past the side ([SideBends.carriedNear]).
 * Null where it lies nearer or past no side, or past a corner.
 */
internal inline fun BSplineSurface.carriedBound(p: Vec3, reach: Double, out: () -> Double = { beyond(p) }): Double? {
    val uv = parameters(p)
    return if (!sideBends.pastOne(uv) || out() <= reach) null else sideBends.carriedNear(uv, point(uv), reach)
}

/**
 * Whether [bendAbout] gives a bend that [fits], which holding for a bend holds for any smaller: a B-spline's own
 * spread is asked only for a point too sharp for it ([SurfaceBends.fits]), not for the sharpest within reach.
 */
internal inline fun Surface.fitsAbout(p: Vec3, reach: Double, out: () -> Double, fits: ValueTest): Boolean {
    if (this is OffsetSurface) return fits.holds(0.0) && bends.fits(p, reach, fits)
    if (this !is BSplineSurface) return fits.holds(bendAbout(p, reach, out))
    carriedBound(p, reach, out)?.let { return fits.holds(it) }
    return bends.fits(p, reach, fits)
}

/**
 * How sharply each open side of a B-spline surface bends along itself within the surface: read at a spread of its
 * points, each standing for the side as far about it as its neighbours lie. A nearest that a search for a point past
 * the side finds on it is alone ([BSplineSurface.alone]) only where the side bends gently as well as the surface: a side
 * that curls outward across the surface brings the surface beside it nearer the point; its bend off the surface is the
 * surface's own. A side the surface closes on, its seam, is no side.
 */
internal class SideBends private constructor(private val sides: List<Side>) {
    /**
     * A side: where u ([alongV] false: the side runs along v) or v is [at]; its spread's [points], the bend of each and
     * the bend there of the surface carried straight on past the side ([carriedBend]), no number where the side all but
     * stops; how far about it each stands for the side, as far as its further neighbour lies ([stands]).
     */
    private class Side(
        val alongV: Boolean,
        val at: Double,
        val points: List<Vec3>,
        val bends: DoubleArray,
        val carried: DoubleArray,
        val stands: DoubleArray,
    ) {
        val reach = stands.max()
        val lookup by lazy { BendLookup.Side(points) }
    }

    /**
     * Whether [uv] lies on an open side of the surface, and if so the bound taken for the bend along the side of its
     * points within [reach] of [p]: the most among the spread that lie that near or near enough to stand for one that
     * does, and half as much again; without bound where the side all but stops. Where [uv] is at a corner the sharper
     * side's. Null where it lies on no side. Measured, not proven, as [SurfaceBends.bound] is.
     */
    fun bendNear(uv: Vec2, p: Vec3, reach: Double): Double? = mostNear(uv, p, reach) { it.bends }

    /**
     * The bound taken for the principal curvatures of the surface carried straight on past the side [uv] lies on, at
     * its points whose side's points lie within [reach] of [p], a point of the side: as [bendNear] takes the side's own.
     * Null where [uv] lies on no side, or at a corner, past which nothing is carried straight on.
     */
    fun carriedNear(uv: Vec2, p: Vec3, reach: Double): Double? {
        var matched: Side? = null
        for (side in sides) {
            if (!side.holds(uv)) continue
            if (matched != null) return null
            matched = side
        }
        val side = matched ?: return null
        return maxInSide(side, side.carried, p, reach) * BEND_MARGIN
    }

    /** Whether [uv] lies on one open side and not at a corner. */
    fun pastOne(uv: Vec2): Boolean {
        var count = 0
        for (side in sides) {
            if (side.holds(uv) && ++count > 1) return false
        }
        return count == 1
    }

    private fun Side.holds(uv: Vec2) = (if (alongV) uv.x else uv.y) == at

    private fun maxInSide(side: Side, values: DoubleArray, p: Vec3, reach: Double): Double {
        var bend = 0.0
        val px = p.x
        val py = p.y
        val pz = p.z
        side.lookup.any(p, reach + side.reach) { k ->
            val q = side.points[k]
            val dx = q.x - px
            val dy = q.y - py
            val dz = q.z - pz
            val limit = reach + side.stands[k]
            if (dx * dx + dy * dy + dz * dz <= limit * limit) {
                bend = maxOf(bend, values[k].takeUnless(Double::isNaN) ?: Double.POSITIVE_INFINITY)
            }
            bend == Double.POSITIVE_INFINITY
        }
        return bend
    }

    private inline fun mostNear(uv: Vec2, p: Vec3, reach: Double, of: (Side) -> DoubleArray): Double? {
        var most: Double? = null
        for (side in sides) {
            if (!side.holds(uv)) continue
            most = maxOf(most ?: 0.0, maxInSide(side, of(side), p, reach) * BEND_MARGIN)
        }
        return most
    }

    /** Whether the surface has an open side where u (if [u], else v) is [t]. */
    fun open(u: Boolean, t: Double): Boolean = sides.any { it.alongV == u && it.at == t }

    companion object {
        /**
         * The open sides of [surface], read at [us] and [vs], its spread, each step cut in [STEPS]; [closedU] where it
         * closes on itself in u.
         */
        fun read(surface: BSplineSurface, us: List<Double>, vs: List<Double>, closedU: Boolean): SideBends {
            val closedV = surface.net.all { row -> row.first().distanceTo(row.last()) <= Tolerance.DEFAULT.linear } &&
                surface.weights?.all { it.first() == it.last() } != false
            val alongV = { u: Double -> side(true, u, finer(vs)) { surface.curved(Vec2(u, it)) } }
            val alongU = { v: Double -> side(false, v, finer(us)) { surface.curved(Vec2(it, v)) } }
            val sides = (if (closedU) emptyList() else listOf(surface.spanU.start, surface.spanU.endInclusive).map(alongV)) +
                (if (closedV) emptyList() else listOf(surface.spanV.start, surface.spanV.endInclusive).map(alongU))
            return SideBends(sides)
        }

        /** A side at [at] read at [along], the surface and its derivatives at each point by [read]. */
        private fun side(alongV: Boolean, at: Double, along: List<Double>, read: (Double) -> BSplineSurface.Curved): Side {
            val n = along.size
            val bends = DoubleArray(n)
            val carried = DoubleArray(n)
            val points = ArrayList<Vec3>(n)
            for (k in 0 until n) {
                val c = read(along[k])
                points += c.point
                fillBends(c, alongV, bends, carried, k)
            }
            val stands = DoubleArray(n)
            for (k in 0 until n - 1) {
                val gap = points[k].distanceTo(points[k + 1])
                if (gap > stands[k]) stands[k] = gap
                if (gap > stands[k + 1]) stands[k + 1] = gap
            }
            return Side(alongV, at, points, bends, carried, stands)
        }

        /**
         * Fills geodesic curvature ([bends]) and straight-carried principal curvature ([carried]) at [c] in one pass,
         * sharing the surface normal and side speed.
         */
        private fun fillBends(c: BSplineSurface.Curved, alongV: Boolean, bends: DoubleArray, carried: DoubleArray, k: Int) {
            val slope = if (alongV) c.dv else c.du
            val turn = if (alongV) c.dvv else c.duu
            val raised = c.du cross c.dv
            val speed = slope.length
            val raisedLen = raised.length
            if (speed <= STOPPED || raisedLen <= STOPPED) {
                bends[k] = Double.NaN
                carried[k] = Double.NaN
                return
            }
            val normal = raised / raisedLen
            bends[k] = abs((slope cross turn) dot normal) / (speed * speed * speed)
            val out = normal cross (slope / speed)
            val raisedTurn = if (alongV) (c.duv cross c.dv) + (c.du cross c.dvv) else (c.duu cross c.dv) + (c.du cross c.duv)
            val half = (turn dot normal) / (speed * speed) * HALF
            val twist = (raisedTurn dot out) / (raisedLen * speed)
            carried[k] = abs(half) + sqrt(half * half + twist * twist)
        }

        private fun finer(samples: List<Double>): List<Double> =
            samples.zipWithNext().flatMap { (from, to) -> (0 until STEPS).map { from + (to - from) * it / STEPS } } + samples.last()

        /** How many steps each step of the spread is read in along a side. */
        private const val STEPS = 4
        private const val BEND_MARGIN = 1.5
        private const val HALF = 0.5

        /** A side's speed below which it all but stops, and its bend has no bound. */
        private const val STOPPED = 1e-12
    }
}
