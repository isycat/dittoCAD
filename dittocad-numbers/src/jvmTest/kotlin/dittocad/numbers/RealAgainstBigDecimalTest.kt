package dittocad.numbers

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every approximation a real gives keeps its bound, |a·2^p − x| < 2^p, checked against values Java's BigDecimal computes
 * independently to far more digits: π by the Gauss–Legendre iteration, the rest by BigDecimal's own arithmetic.
 */
class RealAgainstBigDecimalTest {
    private val random = Random(17)
    private val context = MathContext(1200)

    /** π to 1200 digits by Gauss–Legendre, an algorithm unrelated to the Machin series the real uses. */
    private val pi: BigDecimal = run {
        var a = BigDecimal.ONE
        var b = BigDecimal.ONE.divide(BigDecimal(2).sqrt(context), context)
        var t = BigDecimal("0.25")
        var p = BigDecimal.ONE
        repeat(12) {
            val next = a.add(b).divide(BigDecimal(2), context)
            b = a.multiply(b, context).sqrt(context)
            t = t.subtract(p.multiply(a.subtract(next).pow(2), context), context)
            a = next
            p = p.multiply(BigDecimal(2))
        }
        a.add(b).pow(2, context).divide(t.multiply(BigDecimal(4)), context)
    }

    /** A random expression as a real and as a BigDecimal: sums, products, quotients, roots of rationals and π. */
    private fun expression(depth: Int): Pair<Real, BigDecimal> {
        if (depth == 0 || random.nextInt(4) == 0) {
            return if (random.nextInt(5) == 0) {
                Real.PI to pi
            } else {
                val rational = Rational.of(random.nextLong(-10_000, 10_000), random.nextLong(1, 10_000))
                Real.of(rational) to BigDecimal(rational.numerator.toString()).divide(BigDecimal(rational.denominator.toString()), context)
            }
        }
        val (a, x) = expression(depth - 1)
        val (b, y) = expression(depth - 1)
        return when (random.nextInt(5)) {
            0 -> a + b to x.add(y, context)
            1 -> a - b to x.subtract(y, context)
            2 -> a * b to x.multiply(y, context)
            3 -> if (y.abs() > BigDecimal("1e-6")) a / b to x.divide(y, context) else a to x
            else -> if (x.signum() > 0) a.sqrt() to x.sqrt(context) else a to x
        }
    }

    private fun assertWithinBound(real: Real, expected: BigDecimal, precision: Int) {
        val approximation = BigDecimal(BigInteger(real.node.approximate(precision).toString()))
        val unit = BigDecimal(BigInteger.TWO.pow(maxOf(precision, 0))).divide(BigDecimal(BigInteger.TWO.pow(maxOf(-precision, 0))))
        val error = approximation.multiply(unit).subtract(expected).abs()
        assertTrue(error < unit, "$real at 2^$precision: off by $error, more than $unit")
    }

    @Test
    fun piIsWithinItsBoundToThreeThousandBits() =
        listOf(4, 0, -1, -10, -53, -64, -200, -1000, -3000).forEach { assertWithinBound(Real.PI, pi, it) }

    @Test
    fun everyOperationKeepsItsBound() = repeat(400) {
        val (real, expected) = expression(4)
        listOf(8, 0, -20, -60, -200, -800).forEach { precision -> assertWithinBound(real, expected, precision) }
    }

    @Test
    fun formattedRealsAreCorrectlyRounded() = repeat(300) {
        val (real, expected) = expression(3)
        val places = random.nextInt(0, 40)
        val written = Notation(precision = Precision(places, 1, places)).number(real)
        val rounded = expected.setScale(places, RoundingMode.HALF_UP)
        val reference = if (rounded.signum() == 0) "0" else rounded.stripTrailingZeros().toPlainString()
        assertEquals(reference, written, "$real to $places places")
    }
}
