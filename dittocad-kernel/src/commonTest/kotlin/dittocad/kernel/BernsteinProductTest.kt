package dittocad.kernel

import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.binomials
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A product of two Bernstein polynomials worked from their coefficients is, at every point of the square, the product
 * of their values: a dot product of two points' polynomials, its parts with another's one each, and a part of their
 * cross product, of the degrees a file's B-spline brings (six by eight).
 */
class BernsteinProductTest {
    private fun patch(p: Int, q: Int, parts: Int, seed: Int) =
        BernsteinPatch(p, q, parts, DoubleArray((p + 1) * (q + 1) * parts) { k -> ((k * 37 + seed * 11) % 23 - 11) / 7.0 })

    /** The value of [patch]'s part [k] at ([u], [v]), from its coefficients. */
    private fun valueOf(patch: BernsteinPatch, k: Int, u: Double, v: Double): Double {
        val (bu, bv) = binomials(patch.p) to binomials(patch.q)
        var sum = 0.0
        for (i in 0..patch.p) {
            for (j in 0..patch.q) {
                val share = bu[i] * u.pow(i) * (1 - u).pow(patch.p - i) * bv[j] * v.pow(j) * (1 - v).pow(patch.q - j)
                sum += share * patch.c[(i * (patch.q + 1) + j) * patch.parts + k]
            }
        }
        return sum
    }

    private val points = listOf(0.0, 0.13, 0.5, 0.71, 1.0).flatMap { u -> listOf(0.0, 0.29, 0.62, 1.0).map { u to it } }

    private fun near(a: Double, b: Double) = abs(a - b) <= CLOSE * maxOf(1.0, abs(b))

    @Test
    fun aDotProductIsTheProductOfTheValues() {
        val (a, b) = patch(SIX, EIGHT, 3, 1) to patch(FIVE, SEVEN, 3, 2)
        val dot = a.dot(b)
        val out = DoubleArray(dot.c.size)
        a.dotInto(b, out)
        points.forEach { (u, v) ->
            val wanted = (0 until 3).sumOf { valueOf(a, it, u, v) * valueOf(b, it, u, v) }
            assertTrue(near(valueOf(dot, 0, u, v), wanted), "dot at $u, $v")
            assertTrue(near(valueOf(BernsteinPatch(dot.p, dot.q, 1, out), 0, u, v), wanted), "dot worked into an array at $u, $v")
        }
    }

    @Test
    fun aCrossPartAndADotWithPartsAreTheProductsOfTheValues() {
        val (a, b) = patch(FIVE, EIGHT, 3, 3) to patch(SIX, SEVEN, 3, 4)
        val cross = listOf(1 to 2, 2 to 0, 0 to 1).map { (x, y) -> a.crossPart(x, b, y) }
        val second = patch(4, EIGHT, 3, 5)
        val out = DoubleArray((second.p + cross[0].p + 1) * (second.q + cross[0].q + 1))
        second.dotInto(cross, out)
        val product = BernsteinPatch(second.p + cross[0].p, second.q + cross[0].q, 1, out)
        points.forEach { (u, v) ->
            val (x, y) = (0 until 3).map { valueOf(a, it, u, v) } to (0 until 3).map { valueOf(b, it, u, v) }
            val wanted = listOf(x[1] * y[2] - x[2] * y[1], x[2] * y[0] - x[0] * y[2], x[0] * y[1] - x[1] * y[0])
            wanted.forEachIndexed { k, w -> assertTrue(near(valueOf(cross[k], 0, u, v), w), "cross part $k at $u, $v") }
            val dotted = (0 until 3).sumOf { valueOf(second, it, u, v) * wanted[it] }
            assertTrue(near(valueOf(product, 0, u, v), dotted), "second dotted with the cross at $u, $v")
        }
    }

    private companion object {
        const val FIVE = 5
        const val SIX = 6
        const val SEVEN = 7
        const val EIGHT = 8
        const val CLOSE = 1e-9
    }
}
