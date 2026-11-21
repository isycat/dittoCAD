package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineCurve
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * How many points of edges have been gauged, besides those they are drawn or gauged through, to find where they stray
 * furthest from their faces ([furthestOff]): work, counted and never timed.
 */
internal object StrayWork {
    @Volatile
    var points = 0L
        private set

    fun count() {
        points++
    }
}

/**
 * Where a file's fitted curve is gauged for how far it strays from a surface, from [from] to [to]: a fitted piece of
 * degree n wanders off a surface up to 2n times between the points it was fitted through, so at 2n shares across each
 * piece.
 */
internal fun BSplineCurve.gauged(from: Double, to: Double): List<Double> {
    val each = 2 * degree
    return pieces(from, to).zipWithNext().flatMap { (a, b) -> (1 until each).map { a + (b - a) * it / each } }
}

/**
 * The furthest [gauge] reaches along a curve, gauged at [ts], in order: the furthest of them, and then the furthest
 * between the two either side of it ([Peak]). However finely a curve is gauged, its points miss where it lies furthest
 * by a share of their spacing, and spaced differently, as an edge a move lengthens, they find it further or nearer than
 * before: a motor's B-spline edge, 0.136 µm off its B-spline face just short of a knot, was gauged 0.105 µm off in the
 * file and 0.135 µm once moved, past the resolution only then.
 */
internal fun furthestOff(ts: List<Double>, gauge: (Double) -> Double): Double {
    val gauged = ts.map(gauge)
    val top = gauged.indices.maxBy { gauged[it] }
    val (low, high) = ts[maxOf(top - 1, 0)] to ts[minOf(top + 1, ts.lastIndex)]
    return if (low == high) gauged[top] else Peak(gauge, low, high, ts[top], gauged[top]).found()
}

/**
 * The top of a bump of [gauge] between [low] and [high], gauged highest so far at [start], at [height], sought by Brent's
 * search: a parabola through the three highest found where it leads inwards, and a golden section where it does not.
 */
private class Peak(
    private val gauge: (Double) -> Double,
    private var low: Double,
    private var high: Double,
    start: Double,
    height: Double,
) {
    private val close = (high - low) * PEAK_SPAN

    // The highest found, the second highest and the one before it, as Brent keeps them.
    private var x = start
    private var w = start
    private var v = start
    private var fx = height
    private var fw = height
    private var fv = height
    private var step = 0.0
    private var last = 0.0

    fun found(): Double {
        repeat(PEAK_STEPS) {
            if (abs(x - (low + high) / 2.0) <= 2.0 * close - (high - low) / 2.0) return fx
            take(next())
        }
        return fx
    }

    /** Where to gauge next: where the parabola through the three highest peaks, or a golden section into the wider side. */
    private fun next(): Double {
        val r = (x - w) * (fx - fv)
        val q = (x - v) * (fx - fw)
        var p = (x - v) * q - (x - w) * r
        var twice = 2.0 * (q - r)
        if (twice > 0.0) p = -p else twice = -twice
        val inwards = p > twice * (low - x) && p < twice * (high - x)
        if (abs(last) > close && 2.0 * abs(p) < abs(twice * last) && inwards) {
            last = step
            step = p / twice
        } else {
            last = if (x >= (low + high) / 2.0) low - x else high - x
            step = (1.0 - GOLDEN) * last
        }
        return x + if (abs(step) >= close) {
            step
        } else if (step > 0.0) {
            close
        } else {
            -close
        }
    }

    /** [t] gauged, and the span and the three highest narrowed by it. */
    private fun take(t: Double) {
        val ft = gauge(t).also { StrayWork.count() }
        if (ft >= fx) {
            if (t >= x) low = x else high = x
            v = w
            fv = fw
            w = x
            fw = fx
            x = t
            fx = ft
            return
        }
        if (t < x) low = t else high = t
        if (ft >= fw || w == x) {
            v = w
            fv = fw
            w = t
            fw = ft
        } else if (ft >= fv || v == x || v == w) {
            v = t
            fv = ft
        }
    }
}

/** The golden section's share, `(√5 - 1) / 2`. */
private const val GOLDEN = 0.6180339887498949

/**
 * Within this share of the span between the gauged points either side of the furthest, the furthest is taken as found:
 * a smooth bump's top then to about its square, a ten-thousandth of how far it rises over that span.
 */
private const val PEAK_SPAN = 1e-2

/** The most points sought between ([furthestOff]): golden sections alone shrink the span to [PEAK_SPAN] in 10. */
private const val PEAK_STEPS = 20
