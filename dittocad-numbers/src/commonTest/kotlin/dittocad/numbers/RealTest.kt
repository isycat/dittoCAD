package dittocad.numbers

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Exact reals: what is decided symbolically, what is evaluated, and what is reported when it cannot be decided. */
class RealTest {
    private val two = Real.of(2)
    private val rootTwo = two.sqrt()

    @Test
    fun piHasItsDigits() {
        val fifty = Notation(precision = Precision(decimals = 50, significant = 1, finest = 50))
        assertEquals("3.14159265358979323846264338327950288419716939937511", fifty.number(Real.PI))
    }

    @Test
    fun symbolicEqualitiesAreDecided() {
        assertEquals(Order.Equal, (rootTwo * rootTwo).compare(two))
        assertEquals(Order.Equal, Real.of(8).sqrt().compare(two * rootTwo))
        assertEquals(Order.Equal, Real.of(Rational.of(1, 2)).sqrt().compare(rootTwo / two))
        assertEquals(Order.Equal, ((Real.ONE + rootTwo) * (Real.ONE + rootTwo)).compare(Real.of(3) + two * rootTwo))
        assertEquals(Order.Equal, (Real.PI / Real.of(180) * Real.of(180)).compare(Real.PI))
        assertEquals(Order.Equal, (Real.PI * Real.PI).sqrt().compare(Real.PI))
        assertEquals(Order.Equal, (Real.of(6).sqrt() / Real.of(3).sqrt()).compare(rootTwo))
    }

    @Test
    fun unequalValuesAreOrdered() {
        assertEquals(Order.Less, Real.PI.compare(Real.of(Rational.of(355, 113))))
        assertEquals(Order.Greater, rootTwo.compare(Real.of(Rational.parseOrNull("1.41421356")!!)))
        assertEquals(Order.Greater, (rootTwo + Real.of(3).sqrt()).compare(Real.PI))
        assertEquals(Order.Less, (Real.ONE / (Real.ONE + Real.PI)).compare(Real.of(Rational.of(1, 4))))
    }

    @Test
    fun anEqualityThatCannotBeProvedIsReportedNotGuessed() {
        // √2 + √3 is √(5 + 2√6), but the root of a sum is evaluated rather than kept symbolic, so only evaluation compares them.
        val nested = (Real.of(5) + two * Real.of(6).sqrt()).sqrt()
        assertEquals(Order.Undecided(-200), (rootTwo + Real.of(3).sqrt()).compare(nested, limit = -200))
    }

    @Test
    fun doublesAreTheNearestOnes() {
        assertEquals(sqrt(2.0), rootTwo.toDouble())
        assertEquals(sqrt(3.0), Real.of(3).sqrt().toDouble())
        assertEquals(PI, Real.PI.toDouble())
        assertEquals(1.0 / 3.0, Real.of(Rational.of(1, 3)).toDouble())
        assertEquals(sqrt(2.0) / 2, (Real.ONE / rootTwo).toDouble())
    }

    @Test
    fun theTextIsTheExactValue() {
        assertEquals("√2", rootTwo.toString())
        assertEquals("2·√3", Real.of(12).sqrt().toString())
        assertEquals("1/2·π", (Real.PI / two).toString())
        assertEquals("3 + 2·√2", ((Real.ONE + rootTwo) * (Real.ONE + rootTwo)).toString())
        assertEquals("-1/180·π^-1", (Real.of(-1) / (Real.PI * Real.of(180))).toString())
    }

    @Test
    fun impossibleOperationsSaySo() {
        assertFailsWith<ArithmeticException> { Real.ONE / Real.ZERO }
        assertFailsWith<ArithmeticException> { Real.of(-1).sqrt() }
        assertFailsWith<ArithmeticException> { (Real.ONE - Real.PI).sqrt() }
        assertFailsWith<ArithmeticException> { Rational.ONE / Rational.ZERO }
    }
}
