package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import kotlin.math.nextDown
import kotlin.math.nextUp

// A positive weighted height in every Bernstein coefficient keeps the entire patch clear of the plane.
internal class PlaneStrip private constructor(
    private val acrossU: Boolean,
    private val basis: Basis,
    private val above: Heights,
    private val below: Heights,
) {
    // De Casteljau with positive weights, rounding lower bounds down and omitting the common positive denominator.
    private class Heights(private val a: Double, private val b: Double, private val c: Double) {
        private fun product(value: Double, distance: Double): Double {
            val bound = if (value < 0.0) distance.nextUp() else maxOf(0.0, distance.nextDown())
            return (value * bound).nextDown()
        }

        private fun mix(x: Double, y: Double, at: Double, basis: Basis): Double =
            (product(x, basis.to - at) + product(y, at - basis.from)).nextDown()

        // The three coefficients on [s,t] are the quadratic's blossom at (s,s), (s,t) and (t,t).
        fun positive(s: Double, t: Double, basis: Basis): Boolean {
            val left = mix(a, b, s, basis)
            val right = mix(b, c, s, basis)
            return mix(left, right, s, basis) > 0.0 && mix(left, right, t, basis) > 0.0 &&
                mix(mix(a, b, t, basis), mix(b, c, t, basis), t, basis) > 0.0
        }
    }

    fun clear(low: Vec2, high: Vec2): Boolean {
        val s = if (acrossU) low.x else low.y
        val t = if (acrossU) high.x else high.y
        if (s < basis.from || t > basis.to || s >= t) return false
        return above.positive(s, t, basis) || below.positive(s, t, basis)
    }

    companion object {
        private fun Basis.clamped(): Boolean = knots.first() == from && knots.last() == to

        private fun Basis.quadratic(): Boolean = degree == 2 && count == width && clamped() && (to - from).isFinite()

        fun of(formed: Surface, surface: Surface, inside: List<Int>, margin: Double): PlaneStrip? {
            if (formed !is Plane || surface !is BSplineSurface || inside.isEmpty()) return null
            val acrossU = when {
                surface.basisV.quadratic() -> false
                surface.basisU.quadratic() -> true
                else -> return null
            }
            return strip(formed, surface, inside, margin, acrossU)
        }

        private fun strip(plane: Plane, spline: BSplineSurface, inside: List<Int>, margin: Double, acrossU: Boolean): PlaneStrip? {
            val (across, along) = if (acrossU) spline.basisU to spline.basisV else spline.basisV to spline.basisU
            // Only one span across, so each piece index is the span index along the strip.
            val indices = inside.flatMapTo(LinkedHashSet()) { span -> along.pieces[span].let { it - along.degree..it } }
            val rows = indices.map { k ->
                List(across.width) { j ->
                    val (u, v) = if (acrossU) j to k else k to j
                    val p = plane.frame.toLocal(spline.net[u][v])
                    val w = spline.weights?.get(u)?.get(v) ?: 1.0
                    if (!w.isFinite() || w <= 0.0) return null
                    Homogeneous(p.x * w, p.y * w, p.z * w, w)
                }
            }
            val rounding = checkNotNull(QuadricLevels.of(plane)?.direct).second(rows)
            val error = (rounding.nextUp() + (rows.maxOf { row -> row.maxOf { it.w } } * margin).nextUp()).nextUp()
            if (!error.isFinite() || margin <= 0.0) return null

            fun bounds(sign: Double): Heights {
                val least = { j: Int -> (rows.minOf { sign * it[j].z } - error).nextDown() }
                return Heights(least(0), least(1), least(2))
            }
            return PlaneStrip(acrossU, across, bounds(1.0), bounds(-1.0))
        }
    }
}
