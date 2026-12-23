package dittocad.kernel.blend

import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.binomials
import dittocad.kernel.geometry.crossPatch
import dittocad.kernel.math.Vec3

internal class ContactPolynomial(val points: List<Vec3>) {
    private val degree = points.lastIndex
    private val weights = binomials(degree)
    private val patch by lazy {
        BernsteinPatch(degree, 0, 3, points.flatMap { listOf(it.x, it.y, it.z) }.toDoubleArray())
    }

    fun derivative() = ContactPolynomial(points.zipWithNext { a, b -> (b - a) * degree.toDouble() })

    fun most() = patch.most()

    fun dot(other: ContactPolynomial) = patch.dot(other.patch).c

    fun cross(other: ContactPolynomial) = patch.crossPatch(other.patch)

    fun cross(other: BernsteinPatch) = patch.crossPatch(other)

    operator fun minus(other: ContactPolynomial): ContactPolynomial {
        val n = maxOf(degree, other.degree)
        val a = patch.elevated(n, 0).c
        val b = other.patch.elevated(n, 0).c
        val delta = List(n + 1) { i ->
            val j = i * 3
            Vec3(a[j] - b[j], a[j + 1] - b[j + 1], a[j + 2] - b[j + 2])
        }
        return ContactPolynomial(delta)
    }

    // The Bernstein product gives the coefficients of a de Casteljau step at a polynomial parameter.
    private fun towards(other: ContactPolynomial, t: List<Double>): ContactPolynomial {
        val factors = binomials(t.lastIndex)
        val sums = binomials(degree + t.lastIndex)
        val values = Array(sums.size) { Vec3.ZERO }
        for (i in points.indices) {
            val p = points[i]
            val step = other.points[i] - p
            for (j in t.indices) {
                values[i + j] += (p + step * t[j]) * (weights[i] * factors[j] / sums[i + j])
            }
        }
        return ContactPolynomial(values.asList())
    }

    companion object {
        private tailrec fun along(row: List<ContactPolynomial>, t: List<Double>): ContactPolynomial =
            if (row.size == 1) row.first() else along(row.zipWithNext { a, b -> a.towards(b, t) }, t)

        fun through(net: List<List<Vec3>>, u: List<Double>, v: List<Double>): ContactPolynomial =
            along(net.map { row -> along(row.map { ContactPolynomial(listOf(it)) }, v) }, u)

        fun cubic(values: List<Vec3>): ContactPolynomial {
            val (a, b, c, d) = values
            val degree = values.lastIndex.toDouble()
            // Invert the cubic Bernstein basis at the two trisections.
            val left = (b * 27.0 - a * 8.0 - d) / 6.0
            val right = (c * 27.0 - d * 8.0 - a) / 6.0
            return ContactPolynomial(listOf(a, (left * 2.0 - right) / degree, (right * 2.0 - left) / degree, d))
        }
    }
}
