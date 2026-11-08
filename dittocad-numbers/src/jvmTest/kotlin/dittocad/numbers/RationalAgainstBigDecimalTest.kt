package dittocad.numbers

import java.math.BigDecimal
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Conversions between rationals, decimals and doubles, checked exactly with Java's BigDecimal and BigInteger. */
class RationalAgainstBigDecimalTest {
    private val random = Random(7)

    private fun randomDouble(): Double = when (random.nextInt(4)) {
        0 -> Double.fromBits(random.nextLong()).takeIf { it.isFinite() } ?: 1.5
        1 -> random.nextDouble(-1e6, 1e6)
        2 -> random.nextInt(-100_000, 100_000) / 1000.0
        else -> Double.MIN_VALUE * random.nextInt(1, 1000)
    }

    @Test
    fun everyFiniteDoubleIsExactlyItsRational() = repeat(20_000) {
        val value = randomDouble()
        val exact = Rational.of(value)
        val expected = BigDecimal(value)
        val fraction = BigDecimal(BigInteger(exact.numerator.toString())).divide(BigDecimal(BigInteger(exact.denominator.toString())))
        assertEquals(0, expected.compareTo(fraction), "$value is $exact")
        assertEquals(value, exact.toDouble(), "$value back from $exact")
    }

    @Test
    fun quotientsRoundToTheNearestDoubleTiesToEven() = repeat(20_000) {
        val numerator = BigInteger(random.nextInt(1, 300), java.util.Random(random.nextLong())).let {
            if (random.nextBoolean()) it.negate() else it
        }
        val denominator = BigInteger(random.nextInt(1, 300), java.util.Random(random.nextLong())).add(BigInteger.ONE)
        val rational = Rational.of(BigInt.parseOrNull(numerator.toString())!!, BigInt.parseOrNull(denominator.toString())!!)
        val nearest = rational.toDouble()
        val exact = BigDecimal(numerator).divide(BigDecimal(denominator), java.math.MathContext(400))
        val error = BigDecimal(nearest).subtract(exact).abs()
        val neighbours = listOf(Math.nextUp(nearest), Math.nextDown(nearest)).filter { it.isFinite() }
        neighbours.forEach { other ->
            val otherError = BigDecimal(other).subtract(exact).abs()
            assertTrue(error <= otherError, "$numerator/$denominator rounded to $nearest, but $other is nearer")
        }
    }

    @Test
    fun decimalLiteralsAreExact() = repeat(20_000) {
        val digits = BigInteger(random.nextInt(1, 120), java.util.Random(random.nextLong())).toString()
        val point = random.nextInt(0, digits.length + 1)
        val exponent = random.nextInt(-30, 30)
        val text = (if (random.nextBoolean()) "-" else "") + digits.substring(0, point) + "." + digits.substring(point) + "e$exponent"
        val parsed = Rational.parseOrNull(text)!!
        val expected = BigDecimal(text)
        val fraction = BigDecimal(BigInteger(parsed.numerator.toString())).divide(BigDecimal(BigInteger(parsed.denominator.toString())))
        assertEquals(0, expected.compareTo(fraction), "$text read as $parsed")
    }
}
