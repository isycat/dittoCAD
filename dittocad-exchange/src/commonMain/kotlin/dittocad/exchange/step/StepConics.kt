package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.asinh
import kotlin.math.cosh
import kotlin.math.sinh

/**
 * The arcs of a hyperbola and of a parabola an edge runs along, as the kernel holds them: one rational quadratic
 * B-spline each, exact (Piegl and Tiller, section 7.5). STEP's conics run on without end; an edge uses the arc between
 * its two vertices, which is all of the conic the kernel needs. Each arc's middle control point is where the conic's
 * tangents at its ends meet, and its weight the cosine of the arc's half turn: for a hyperbola its hyperbolic cosine,
 * for a parabola one.
 */
internal object StepConics {
    /**
     * The arc of the hyperbola `a cosh t x + b sinh t y` about [frame], the branch STEP's HYPERBOLA is, between the
     * points of it nearest [from] and [to].
     */
    fun hyperbolaArc(frame: Frame, a: Double, b: Double, from: Vec3, to: Vec3): BSplineCurve {
        val at = { t: Double -> frame.origin + frame.x * (a * cosh(t)) + frame.y * (b * sinh(t)) }
        val (low, high) = ends(asinh(frame.toLocal(from).y / b), asinh(frame.toLocal(to).y / b))
        val (middle, half) = (low + high) / 2 to (high - low) / 2
        val corner = frame.origin + frame.x * (a * cosh(middle) / cosh(half)) + frame.y * (b * sinh(middle) / cosh(half))
        return arc(at(low), corner, at(high), cosh(half))
    }

    /** The arc of the parabola `f t² x + 2 f t y` about [frame], STEP's PARABOLA, between the points of it nearest [from] and [to]. */
    fun parabolaArc(frame: Frame, focal: Double, from: Vec3, to: Vec3): BSplineCurve {
        val at = { t: Double -> frame.origin + frame.x * (focal * t * t) + frame.y * (2 * focal * t) }
        val (low, high) = ends(frame.toLocal(from).y / (2 * focal), frame.toLocal(to).y / (2 * focal))
        return arc(at(low), frame.origin + frame.x * (focal * low * high) + frame.y * (focal * (low + high)), at(high), 1.0)
    }

    /** The conic's parameters at an edge's two vertices, in the order the conic runs. */
    private fun ends(first: Double, second: Double): Pair<Double, Double> {
        if (first == second) throw StepException("an edge along a conic starts and ends at one point of it")
        return minOf(first, second) to maxOf(first, second)
    }

    private fun arc(start: Vec3, corner: Vec3, end: Vec3, weight: Double): BSplineCurve =
        BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(start, corner, end), listOf(1.0, weight, 1.0))
}
