package dittocad.numbers

import kotlin.math.abs
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Trigonometry on exact reals: symbolic at whole twelfths of π, certified everywhere else. */
class TrigonometryTest {
    private fun twelfths(n: Long) = Real.PI * Real.of(Rational.of(n, 12L))

    private fun root(n: Long) = Real.of(n).sqrt()

    private val half = Real.of(Rational.of(1L, 2L))

    private fun assertExactly(expected: Real, actual: Real, what: String) {
        assertNotNull(actual.terms, "$what is symbolic: $actual")
        assertEquals(Order.Equal, actual.compare(expected), "$what: $actual, not $expected")
    }

    @Test
    fun atWholeTwelfthsOfPiTheValuesAreExact() {
        assertExactly(half, twelfths(2).sin(), "sin(π/6)")
        assertExactly(root(2) * half, twelfths(3).cos(), "cos(π/4)")
        assertExactly((root(6) + root(2)) * Real.of(Rational.of(1L, 4L)), twelfths(5).sin(), "sin(5π/12)")
        assertExactly(half, twelfths(-14).sin(), "sin(−7π/6)")
        assertExactly(-root(3) * half, twelfths(10).cos(), "cos(5π/6)")
        assertExactly(-(root(6) - root(2)) * Real.of(Rational.of(1L, 4L)), twelfths(17).cos(), "cos(17π/12)")
        assertExactly(Real.ONE, twelfths(-18).sin(), "sin(−3π/2)")
        assertExactly(root(3), twelfths(4).tan(), "tan(π/3)")
        assertExactly(Real.of(2L) - root(3), twelfths(13).tan(), "tan(13π/12)")
        assertFailsWith<ArithmeticException> { twelfths(6).tan() }
    }

    @Test
    fun theInversesGiveTwelfthsOfPiExactly() {
        assertExactly(twelfths(3), Real.ONE.atan(), "atan(1)")
        assertExactly(twelfths(1), (Real.of(2L) - root(3)).atan(), "atan(2 − √3)")
        assertExactly(twelfths(-2), (-root(3) / Real.of(3L)).atan(), "atan(−√3/3)")
        assertExactly(twelfths(4), (root(3) * half).asin(), "asin(√3/2)")
        assertExactly(twelfths(-6), (-Real.ONE).asin(), "asin(−1)")
        assertExactly(twelfths(4), half.acos(), "acos(1/2)")
        assertExactly(twelfths(9), atan2(Real.ONE, -Real.ONE), "atan2(1, −1)")
        assertExactly(twelfths(-6), atan2(-Real.ONE, Real.ZERO), "atan2(−1, 0)")
        assertFailsWith<ArithmeticException> { Real.of(2L).asin() }
    }

    @Test
    fun elsewhereTheyRoundAsKotlinsDo() {
        val values = listOf(1.0, -0.3, 2.5, 7.0, 100.0, 1000.0, 1e20, 0.001)
        values.forEach { x ->
            val exact = Real.of(x)
            assertNull(exact.sin().terms, "sin($x) is computed")
            listOf(
                "sin" to (exact.sin().toDouble() to kotlin.math.sin(x)),
                "cos" to (exact.cos().toDouble() to kotlin.math.cos(x)),
                "atan" to (exact.atan().toDouble() to kotlin.math.atan(x)),
            ).forEach { (name, pair) ->
                val (ours, kotlins) = pair
                assertTrue(abs(ours - kotlins) <= kotlins.ulp, "$name($x): $ours, Kotlin's $kotlins")
            }
        }
        listOf(0.3, -0.9, 0.999).forEach { x ->
            assertTrue(abs(Real.of(x).asin().toDouble() - kotlin.math.asin(x)) <= kotlin.math.asin(x).ulp, "asin($x)")
            assertTrue(abs(Real.of(x).acos().toDouble() - kotlin.math.acos(x)) <= kotlin.math.acos(x).ulp, "acos($x)")
        }
    }

    @Test
    fun theyHoldToAThousandBits() {
        val x = Real.of(Rational.of(7L, 5L))
        val identity = x.sin() * x.sin() + x.cos() * x.cos() - Real.ONE
        assertTrue(identity.node.approximate(-1000).abs() <= BigInt.ONE, "sin² + cos² = 1 to 2^-1000")
        val fifth = Real.of(Rational.of(1L, 5L))
        val machin = Real.of(4L) * fifth.atan() - Real.of(Rational.of(1L, 239L)).atan() - twelfths(3)
        assertTrue(machin.node.approximate(-1000).abs() <= BigInt.ONE, "4·atan(1/5) − atan(1/239) = π/4 to 2^-1000")
        val doubled = (x * Real.of(2L)).sin() - Real.of(2L) * x.sin() * x.cos()
        assertTrue(doubled.node.approximate(-1000).abs() <= BigInt.ONE, "sin 2x = 2 sin x cos x to 2^-1000")
    }
}
