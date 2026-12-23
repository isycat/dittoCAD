package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Circular sections of the side round run into the ellipse cut on its cylinder by the bisector of the two slopes. */
internal class ConeMitre(
    private val rim: Circle,
    private val slope: Double,
    private val wall: Vec3,
    private val radius: Double,
    from: Vec3,
    to: Vec3,
) {
    private val z = rim.frame.z
    private val start = rim.frame.offAxis(from)
    private val x = radial(from)
    private val along = (z cross wall).let { if ((it dot x) < 0.0) -it else it }
    private val end = radial(to)
    private val cosine = 1.0 / hypot(1.0, slope)
    private val sine = slope * cosine
    private val offset = (rim.radius - radius) * (end dot wall) + radius

    private fun radial(p: Vec3): Vec3 {
        val delta = p - rim.frame.origin
        return (delta - z * (delta dot z)).normalized()
    }

    private class Row(val point: Vec3, val weight: Double)

    fun patch(fit: Tolerance): BSplineSurface? {
        if (start >= rim.radius || radius >= start) return null
        if ((x dot end) <= 0.0 || (end dot along) <= fit.angular) return null
        val initial = (start - radius * cosine) * (x dot wall) + radius
        if (abs(offset - initial) > fit.linear || abs(x dot wall) <= fit.angular) return null
        return Net().surface()
    }

    private inner class Net {
        // The direction on the cone turns by its half-angle tangent. Its first rate keeps the ball centre on the offset wall.
        private val half = ((z cross x) dot end) / (1.0 + (x dot end))
        private val rate = (z cross x) * (2.0 * half)
        private val den = listOf(1.0, 1.0, 1.0 + half * half)
        private val turn = listOf(x, x + rate / 2.0, end * den.last())
        private val growth = -(start - radius * cosine) * (rate dot wall) / (x dot wall)
        private val reach = listOf(start, start + growth / 2.0, rim.radius)
        private val height = reach.map { (it - rim.radius) / slope }

        private val side = run {
            val foot = x * (start - radius * cosine) + z * (height.first() + radius * sine) + wall * radius
            val change = x * growth + rate * (start - radius * cosine) + z * (growth / slope)
            val lift = radius * (1.0 - (wall dot end)) * sine / (1.0 + cosine)
            val tip = end * (rim.radius - radius) + wall * radius + z * lift
            listOf(foot, foot + change / 2.0, tip * den.last())
        }

        // The middle control lies on the wall and the cone's tangent plane, initially moving with the ball.
        private val contact = cosine * (x dot wall)
        private val change = cosine * (rate dot wall)
        private val first = sqrt((1.0 + contact) / 2.0)
        private val last = sqrt((1.0 + (end dot wall)) / 2.0)
        private val factor = first / (along dot x)
        private val delta = (change / (4.0 * first) - factor * (rate dot along)) / (along dot x)
        private val scale = listOf(factor, factor + delta / 2.0, last / (along dot end))
        private val high = height.first() + radius * sine * contact / (1.0 + contact)
        private val rise = growth / slope + radius * sine * change / ((1.0 + contact) * (1.0 + contact))
        private val lift = listOf(high * factor, high * scale[1] + rise * factor / 2.0, 0.0)

        private fun controls(i: Int, j: Int): List<Row> {
            val weight = (turn[i] dot along) * scale[j]
            val horizontal = den[i] * (rim.radius * scale[j] + slope * lift[j]) - (turn[i] dot wall) * offset * scale[j]
            val centre = wall * (offset * weight) + along * horizontal + z * ((turn[i] dot along) * lift[j])
            return listOf(
                Row(side[i], den[i]),
                Row(centre, weight),
                Row(turn[i] * reach[j] + z * (den[i] * height[j]), den[i]),
            )
        }

        // The product of two quadratics in the Bernstein basis has degree four.
        private fun controls(k: Int): List<Row> {
            val pairs = den.indices.filter { k - it in den.indices }
            val weights = listOf(1.0, 2.0, 1.0)
            val sum = pairs.sumOf { weights[it] * weights[k - it] }
            val terms = pairs.map { i -> controls(i, k - i) to weights[i] * weights[k - i] / sum }
            return den.indices.map { column ->
                val p = terms.fold(Vec3.ZERO) { acc, (row, share) -> acc + row[column].point * share }
                Row(p, terms.sumOf { (row, share) -> row[column].weight * share })
            }
        }

        fun surface(): BSplineSurface? {
            if (growth <= 0.0 || reach[1] > rim.radius) return null
            val degree = turn.lastIndex + den.lastIndex
            val rows = (0..degree).map { controls(it) }
            if (rows.any { row -> row.any { it.weight <= 0.0 } }) return null
            val points = rows.map { row -> row.map { rim.frame.origin + it.point / it.weight } }
            val weights = rows.map { row -> row.map { it.weight } }
            return BSplineSurface(degree, den.lastIndex, knots(degree), knots(den.lastIndex), points, weights)
        }

        private fun knots(degree: Int) = List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 }
    }
}
