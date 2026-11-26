package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.LargestOf
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * How sharply a B-spline surface bends, as a search for where it meets another surface asks: at each of a spread of
 * its points ([sampled], no two neighbours of which lie further apart than [spread]), and near the points its net
 * closes to, a side of it brought to one point, by the bend at the surface's point nearest one given, which the asker
 * measures on the surface it searches. What is read holds nothing of the surface: a copy of it a thread traces on
 * reads it as its own ([BSplineSurface.shapeRead]).
 */
internal class SurfaceBends(sampled: List<Bend>, private val spread: Double) {
    /** How sharply the surface bends at [point], no number where the net folds there; [closing] where the net closes to that point. */
    class Bend(val point: Vec3, val bend: Double, val closing: Boolean)

    /**
     * Those of the spread where the net does not close to a point, each standing for the surface about it: their points
     * number by number, and their bends, without bound at a fold. Kept as numbers, not as the bends read: a spread of
     * tens of thousands to a surface, on many surfaces in one search, filled the memory a test may take.
     */
    private val xs: DoubleArray
    private val ys: DoubleArray
    private val zs: DoubleArray
    private val values: DoubleArray

    init {
        val open = sampled.filterNot { it.closing }
        xs = DoubleArray(open.size) { open[it].point.x }
        ys = DoubleArray(open.size) { open[it].point.y }
        zs = DoubleArray(open.size) { open[it].point.z }
        values = DoubleArray(open.size) { open[it].bend }
    }

    /** The points the net closes to, each once, however many of the spread a side of the net brings to it. */
    val closings: List<Vec3> = sampled.filter { it.closing }.fold(emptyList()) { kept, at ->
        if (kept.any { it.distanceTo(at.point) <= spread * SAME_CLOSING }) kept else kept + at.point
    }

    /** The spread in a tree: the few near a point are found without measuring to every one, thousands on a file's surface. */
    private val tree =
        BoxTree(List(values.size) { pointAt(it).let { p -> Aabb(p, p) } }, DoubleArray(values.size) { unbounded(values[it]) })

    /** The sharpest bend at any of them. */
    private val sharpest: Double = values.maxOfOrNull { unbounded(it) } ?: Double.POSITIVE_INFINITY

    private fun unbounded(bend: Double) = if (bend.isNaN()) Double.POSITIVE_INFINITY else bend

    private fun pointAt(at: Int) = Vec3(xs[at], ys[at], zs[at])

    /** How far the point of the spread [at] lies from [p]. */
    private fun distance(at: Int, p: Vec3): Double {
        val x = xs[at] - p.x
        val y = ys[at] - p.y
        val z = zs[at] - p.z
        return sqrt(x * x + y * y + z * z)
    }

    /**
     * A bound taken for the principal curvatures of the surface's points within [reach] of [p]: the most among those
     * of the spread that lie that near, or near enough to stand for one that does, and half as much again. It is
     * measured, not proven: a surface that bends far more sharply between those points than at any of them would
     * escape it. Near a point the net closes to the surface bends the more sharply the nearer that point, without
     * bound at it, and no spread of points stands for that: the bend is measured there itself ([towards]), by [bendNear]
     * where the surface's point nearest one about [p] is found sooner than from nothing, and those of the spread nearer
     * the point than anything within reach of [p] stand for none of it.
     */
    fun bound(p: Vec3, reach: Double, bendNear: (Vec3) -> Double): Double {
        TracingWork.bendSearches++
        val near = reach + spread
        val closing = closings.minByOrNull { it.distanceTo(p) }?.takeIf { it.distanceTo(p) <= near }
        val clear = closing?.let { it.distanceTo(p) - reach } ?: 0.0
        val most = tree.largestOf(p, near, Standing(p, near, closing, clear))
        val towards = closing?.let { towards(it, p, reach, bendNear) }
        return maxOf(if (most.isNaN()) (if (towards == null) sharpest else 0.0) else most, towards ?: 0.0) * BEND_MARGIN
    }

    /**
     * The bends of the spread that stand within [near] of [p], and no nearer [closing], where there is one, than [clear]:
     * a node all of whose points lie beyond reach, or nearer the closing point than that, holds none that stand. One
     * object for each bound asked, not two functions, a search state and the bound boxed.
     */
    private inner class Standing(val p: Vec3, val near: Double, val closing: Vec3?, val clear: Double) : LargestOf {
        override fun holds(box: Aabb): Boolean = nearest(box, p) <= near && (closing == null || farthest(box, closing) >= clear)

        override fun of(index: Int): Double {
            val stands = distance(index, p) <= near && (closing == null || distance(index, closing) >= clear)
            return if (stands) unbounded(values[index]) else Double.NaN
        }
    }

    /**
     * Whether the bound [bound] takes, given [bendNear], [fits], which holding for a bound holds for any smaller: as
     * [fitsClearOfClosings] answers where no point the net closes to lies near, which reads only the points that could
     * fail it, and from the bound itself where one does. A walk tries a step at a dozen lengths, most of them too long,
     * and each is told so by the first point too sharp for it, not by the sharpest of all within reach.
     */
    fun fits(p: Vec3, reach: Double, bendNear: (Vec3) -> Double, fits: (Double) -> Boolean): Boolean =
        if (closings.any { it.distanceTo(p) <= reach + spread }) fits(bound(p, reach, bendNear)) else fitsClearOfClosings(p, reach, fits)

    /**
     * Whether the bound [bound] takes where no point the net closes to lies within [reach] of [p], without bound where
     * one does, [fits], which holding for a bound holds for any smaller. Asked thousands of times along each trace, it
     * reads only the points that could fail it, not every one within reach to find the most.
     */
    fun fitsClearOfClosings(p: Vec3, reach: Double, fits: (Double) -> Boolean): Boolean {
        val near = reach + spread
        val fitting = { bend: Double -> fits(bend * BEND_MARGIN) }
        return when {
            closings.any { it.distanceTo(p) <= near } -> fits(Double.POSITIVE_INFINITY)
            fitting(sharpest) -> true
            else -> {
                val standing = { at: Int -> distance(at, p) <= near }
                val fails = tree.any(p, near, fitting) { at -> standing(at) && !fitting(unbounded(values[at])) }
                !fails && tree.any(p, near, { false }, standing)
            }
        }
    }

    /**
     * How sharply the surface bends within [reach] of [p], near [closing], a point its net closes to: as it does at
     * [p] and where it comes nearest the point within that reach, whichever is more. Without bound where the point
     * itself lies about that near ([closesWithin]).
     */
    private fun towards(closing: Vec3, p: Vec3, reach: Double, bendNear: (Vec3) -> Double): Double {
        val away = p.distanceTo(closing)
        if (away <= CLOSING_CLEAR * reach) return Double.POSITIVE_INFINITY
        return maxOf(unbounded(bendNear(p)), unbounded(bendNear(p + (closing - p) * (reach / away))))
    }

    /** Whether a point the net closes to lies so near [p] that the bend within [reach] of it has no bound. */
    fun closesWithin(p: Vec3, reach: Double): Boolean = closings.any { it.distanceTo(p) <= CLOSING_CLEAR * reach }

    companion object {
        /**
         * The bends of a surface read at a spread of its parameters, [us] by [vs], each by [bend]. Each of the spread stands for the surface as far about it as its
         * neighbours lie. Where that is wider than the radius of the sharpest bend found, as across a long piece of high
         * degree with one tight corner, the corner would stand for the surface a long way round it, and every search
         * there would work as finely as the corner asks: the bends are then read in more steps, up to [FINER] times as
         * many each way, no wider than that radius. Where it bends at all, a way read far more coarsely than the other
         * is read as finely as that too: each stands for as far about it as its furthest neighbour, and a band read
         * across in one step stood for the whole band's width along it, its bent ends for its flat middle.
         */
        fun read(us: List<Double>, vs: List<Double>, bend: (Vec2) -> Bend): SurfaceBends {
            val bendsOver = { alongU: List<Double>, alongV: List<Double> -> alongU.map { u -> alongV.map { v -> bend(Vec2(u, v)) } } }
            val coarse = bendsOver(us, vs)
            val (gapU, gapV) = gaps(coarse)
            val sharpest = coarse.flatten().maxOfOrNull { if (it.bend.isNaN()) 0.0 else it.bend } ?: 0.0
            val even = { gap: Double, other: Double -> if (sharpest > 0.0 && other > 0.0) ceil(gap / other) else 1.0 }
            val steps = { gap: Double, other: Double -> maxOf(ceil(gap * sharpest), even(gap, other)).toInt().coerceIn(1, FINER) }
            val (stepsU, stepsV) = within(us.size, vs.size, steps(gapU, gapV), steps(gapV, gapU))
            if (stepsU == 1 && stepsV == 1) return SurfaceBends(coarse.flatten(), maxOf(gapU, gapV))
            val fine = bendsOver(finer(us, stepsU), finer(vs, stepsV))
            return SurfaceBends(fine.flatten(), gaps(fine).let { maxOf(it.first, it.second) })
        }

        /**
         * [stepsU] and [stepsV] steps between each two of [us] and [vs] samples, fewer where the points they make
         * would be more than [MOST_BENDS]: each as far fewer as the other, never fewer than one. Read more coarsely,
         * each point stands for the surface further about it and the bound it gives is more, never less: searches
         * there work more finely than they need, never too coarsely. A file's spline of a few hundred samples each
         * way, read sixteen times as finely each way, made tens of millions of points and stopped a clash search of
         * the whole assembly with no memory left (MiniSB, 2026-11-21).
         */
        private fun within(us: Int, vs: Int, stepsU: Int, stepsV: Int): Pair<Int, Int> {
            val points = { u: Int, v: Int -> ((us - 1).toLong() * u + 1) * ((vs - 1).toLong() * v + 1) }
            var (u, v) = stepsU to stepsV
            while (points(u, v) > MOST_BENDS && (u > 1 || v > 1)) {
                if (u >= v && u > 1) u-- else v--
            }
            return u to v
        }

        /** The most points the bends are read at more finely than the surface's own spread. */
        private const val MOST_BENDS = 65_536L

        /** The furthest apart two neighbours of [bends] lie, along its rows and along its columns. */
        private fun gaps(bends: List<List<Bend>>): Pair<Double, Double> {
            val alongU = bends.zipWithNext().maxOfOrNull { (row, next) -> row.indices.maxOf { row[it].point.distanceTo(next[it].point) } }
            val alongV = bends.maxOf { row -> row.zipWithNext().maxOfOrNull { (here, next) -> here.point.distanceTo(next.point) } ?: 0.0 }
            return (alongU ?: 0.0) to alongV
        }

        /** [samples] with as many steps as [steps] between each two of them. */
        private fun finer(samples: List<Double>, steps: Int): List<Double> =
            samples.zipWithNext().flatMap { (from, to) -> (0 until steps).map { from + (to - from) * it / steps } } + samples.last()

        /** How many times as many steps, at most, the bends are read in each way. */
        private const val FINER = 16
        private const val BEND_MARGIN = 1.5

        /** How many times a search's reach a point the net closes to lies clear of it, for the bend to be measured and not without bound. */
        private const val CLOSING_CLEAR = 2.0

        /** The share of the spread's widest gap within which two of its points the net closes to are one point. */
        private const val SAME_CLOSING = 1e-6
    }
}

/** How far the point of [box] nearest [p] lies from it: nothing inside it. */
private fun nearest(box: Aabb, p: Vec3): Double = Vec3(
    maxOf(box.min.x - p.x, 0.0, p.x - box.max.x),
    maxOf(box.min.y - p.y, 0.0, p.y - box.max.y),
    maxOf(box.min.z - p.z, 0.0, p.z - box.max.z),
).length

/** How far the point of [box] farthest from [p] lies from it. */
private fun farthest(box: Aabb, p: Vec3): Double = Vec3(
    maxOf(p.x - box.min.x, box.max.x - p.x),
    maxOf(p.y - box.min.y, box.max.y - p.y),
    maxOf(p.z - box.min.z, box.max.z - p.z),
).length
