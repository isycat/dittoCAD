package dittocad.numbers

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The formatter's rounding of doubles, in millimetres and in inches, against BigDecimal's on their exact values. */
class NotationAgainstBigDecimalTest {
    private val random = Random(23)

    private fun randomDouble(): Double = when (random.nextInt(4)) {
        0 -> Double.fromBits(random.nextLong()).takeIf { it.isFinite() && Math.abs(it) < 1e25 } ?: 0.5
        1 -> random.nextDouble(-1000.0, 1000.0)
        2 -> random.nextInt(-1_000_000, 1_000_000) / 2000.0
        else -> random.nextDouble(-1e-6, 1e-6)
    }

    /** [value] written as the precision says, by BigDecimal: the places for its magnitude, then half-up rounding. */
    private fun reference(value: BigDecimal, precision: Precision): String {
        if (value.signum() == 0) return "0"
        val exponent = value.precision() - value.scale() - 1
        val places = precision.placesFor(exponent)
        val rounded = value.setScale(places, RoundingMode.HALF_UP)
        return if (rounded.signum() == 0) "0" else rounded.stripTrailingZeros().toPlainString()
    }

    private fun randomPrecision() = Precision(random.nextInt(0, 8), random.nextInt(1, 8), random.nextInt(8, 16))

    @Test
    fun doublesInMillimetresRoundAsBigDecimalDoes() = repeat(50_000) {
        val value = randomDouble()
        val precision = randomPrecision()
        assertEquals(reference(BigDecimal(value), precision), Notation(precision = precision).number(value), "$value with $precision")
    }

    @Test
    fun doublesInInchesRoundAsBigDecimalDoes() = repeat(20_000) {
        val value = randomDouble()
        val precision = randomPrecision()
        // value / 25.4 is the double's exact decimal times 5/127: cut 60 digits past its own, which settles every rounding.
        val exact = BigDecimal(value).multiply(BigDecimal(5))
        val inches = exact.divide(BigDecimal(127), exact.scale() + 60, RoundingMode.DOWN)
        assertEquals(
            reference(inches, precision),
            Notation(lengthUnit = LengthUnit.INCH, precision = precision).length(value).removeSuffix(" in"),
            "$value mm in inches with $precision",
        )
    }

    @Test
    fun integersOfAnySizeAreWrittenInFull() = repeat(2000) {
        val integer = BigInteger(random.nextInt(1, 400), java.util.Random(random.nextLong()))
        val rational = Rational.of(BigInt.parseOrNull(integer.toString())!!, BigInt.ONE)
        assertEquals(integer.toString(), Notation.DEFAULT.number(Real.of(rational)))
    }
}
