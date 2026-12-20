package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal class ConicBand(
    private val cone: Cone,
    private val normal: Vec3,
    private val along: Vec3,
    private val distance: Double,
    radii: List<Double>,
    private val shifts: ClosedFloatingPointRange<Double>,
) {
    private val limits = radii.sorted()
    private val least = parameter(limits.first() + shifts.start)
    private val most = parameter(limits.last() + shifts.endInclusive)

    // The rolling centre is a rational hyperbola. Dividing by its radius gives the common denominator 1 - t^4.
    private val binomials = listOf(1.0, 4.0, 6.0, 4.0, 1.0)
    private val degree = binomials.lastIndex
    private val knots = List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 }
    private val controls = binomials.indices.map(::powers)
    private val weights = controls.map { 1 - it.last() }
    private val net = controls.map { row -> limits.map { r -> point(row, r) } }
    val surface = BSplineSurface(degree, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights.map { listOf(it, it) })

    private fun parameter(r: Double) = sqrt((r - abs(distance)) / (r + abs(distance)))

    // The coefficient of each power in a Bernstein row is its elementary symmetric mean of the two ends.
    private fun powers(index: Int): List<Double> {
        val coefficients = DoubleArray(degree + 1)
        coefficients[0] = 1.0
        repeat(degree) { j ->
            val t = if (j < index) most else least
            for (k in degree downTo 1) coefficients[k] += t * coefficients[k - 1]
        }
        return binomials.mapIndexed { i, choose -> coefficients[i] / choose }
    }

    private fun point(row: List<Double>, r: Double): Vec3 {
        val w = 1 - row.last()
        val x = sign(distance) * r * (1 - 2 * row[2] + row.last())
        val y = 2 * r * (row[1] - row[degree - 1])
        val m = cone.slope
        val z = (1 + m * m) * abs(distance) / m * (1 + 2 * row[2] + row.last()) - (cone.radius / m + m * r) * w
        return cone.frame.origin + (normal * x + along * y + cone.frame.z * z) / w
    }

    private fun border(i: Int) = BSplineCurve(degree, knots, net.map { it[i] }, weights)

    private fun at(i: Int, shift: Double) = (parameter(limits[i] + shift) - least) / (most - least)

    fun contact(i: Int) = border(i).point(at(i, shifts.start))

    fun link(start: Vertex, end: Vertex, i: Int): Edge = Edge(border(i), at(i, shifts.start), at(i, shifts.endInclusive), start, end)
}
