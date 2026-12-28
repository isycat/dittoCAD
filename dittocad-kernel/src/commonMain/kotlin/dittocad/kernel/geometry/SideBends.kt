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
    fun carriedNear(uv: Vec2, p: Vec3, reach: Double): Double? = mostNear(uv, p, reach) { it.carried }.takeIf { pastOne(uv) }

    /** Whether [uv] lies on one open side and not at a corner. */
    fun pastOne(uv: Vec2): Boolean = sides.count { it.holds(uv) } == 1

    private fun Side.holds(uv: Vec2) = (if (alongV) uv.x else uv.y) == at

    private inline fun mostNear(uv: Vec2, p: Vec3, reach: Double, of: (Side) -> DoubleArray): Double? {
        var most: Double? = null
        for (side in sides) {
            if (!side.holds(uv)) continue
            val values = of(side)
            var bend = 0.0
            side.lookup.any(p, reach + side.reach) { k ->
                val stands = side.points[k].distanceTo(p) <= reach + side.stands[k]
                if (stands) bend = maxOf(bend, values[k].takeUnless(Double::isNaN) ?: Double.POSITIVE_INFINITY)
                bend == Double.POSITIVE_INFINITY
            }
            most = maxOf(most ?: 0.0, bend * BEND_MARGIN)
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
            val values = along.map(read)
            val bends = DoubleArray(values.size) { k -> sideways(values[k], alongV) }
            val carried = DoubleArray(values.size) { k -> carriedBend(values[k], alongV) }
            val points = values.map { it.point }
            val apart = points.zipWithNext { a, b -> a.distanceTo(b) }
            val stands = DoubleArray(points.size) { k -> maxOf(apart.getOrElse(k - 1) { 0.0 }, apart.getOrElse(k) { 0.0 }) }
            return Side(alongV, at, points, bends, carried, stands)
        }

        /**
         * How sharply the side bends at [c] within the surface, its geodesic curvature: the part of its turn that lies
         * along the surface across the side. The part off the surface is the surface's own bend along the side, which
         * [BSplineSurface.alone] bounds by the surface's bends. No number where the side all but stops or the surface has
         * no normal.
         */
        private fun sideways(c: BSplineSurface.Curved, alongV: Boolean): Double {
            val (slope, turn) = if (alongV) c.dv to c.dvv else c.du to c.duu
            val (raised, speed) = (c.du cross c.dv) to slope.length
            if (speed <= STOPPED || raised.length <= STOPPED) return Double.NaN
            return abs((slope cross turn) dot raised.normalized()) / (speed * speed * speed)
        }

        /**
         * The most the surface carried straight on past a side bends at [c], a point of the side: along its lines it
         * does not bend, along the side it bends as the surface does that way, and the two ways twist into each other
         * as the normal turns across as it runs along the side. How sharply the surface bends across the side plays
         * no part. No number where the side all but stops or the surface has no normal.
         */
        private fun carriedBend(c: BSplineSurface.Curved, alongV: Boolean): Double {
            val (slope, turn) = if (alongV) c.dv to c.dvv else c.du to c.duu
            val (raised, speed) = (c.du cross c.dv) to slope.length
            if (speed <= STOPPED || raised.length <= STOPPED) return Double.NaN
            val normal = raised.normalized()
            val out = normal cross (slope / speed)
            val raisedTurn = if (alongV) (c.duv cross c.dv) + (c.du cross c.dvv) else (c.duu cross c.dv) + (c.du cross c.duv)
            val half = (turn dot normal) / (speed * speed) * HALF
            val twist = (raisedTurn dot out) / (raised.length * speed)
            return abs(half) + sqrt(half * half + twist * twist)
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
