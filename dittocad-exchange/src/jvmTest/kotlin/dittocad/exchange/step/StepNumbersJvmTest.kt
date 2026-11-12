package dittocad.exchange.step

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every real of a STEP file reads as the JVM reads its text, which is the double nearest it: those the parser reckons
 * from their digits, and those of more digits than a double holds, whose text it hands on. Only the JVM's own reading
 * is known to round to the nearest, so it is the measure here.
 */
class StepNumbersJvmTest {
    private fun read(written: String): StepValue = StepFile.parse(stepOf(written)).entities.getValue(1).attributes().single()

    /** What the JVM reads [written] as, a zero put after a point that ends its digits, as STEP lets one. */
    private fun nearest(written: String): Double =
        written.uppercase().replace(".E", ".0E").let { if (it.endsWith('.')) "${it}0" else it }.toDouble()

    @Test
    fun aRealOfMoreDigitsThanADoubleHoldsReadsAsTheNearestDouble() {
        val written = listOf(
            "0.30000000000000004", "12.70000000000000107", "-25.39999999999999858", "3.7037036700000004E-5", "9007199254740993.",
            "9007199254740993.0E0", "9007199254740992.E22", "1.E23", "1.E-23", "4.9E-324", "1.7976931348623157E308",
            "179769313486231570000000000000000.0", "0.000000000000000000000000000001", "5.E-0000000000000000000001",
        )
        written.forEach { assertEquals(StepValue.Number(nearest(it)), read(it), it) }
    }

    /** Digits of every length up to more than a double holds, a point at every place among them, and exponents either side of exact. */
    @Test
    fun realsOfEveryLengthAndScaleReadAsTheJvmReadsThem() {
        val written = (1..DIGITS.length).flatMap { length ->
            (0..length).flatMap { point ->
                val plain = "${DIGITS.take(point).ifEmpty { "0" }}.${DIGITS.substring(point, length)}"
                (listOf("") + EXPONENTS.map { "E$it" }).flatMap { exponent -> listOf("$plain$exponent", "-$plain$exponent") }
            }
        }
        written.forEach { assertEquals(StepValue.Number(nearest(it)), read(it), it) }
    }

    /** A double's own value written out in full, and the numbers halfway to its neighbours, at every length they are cut to. */
    @Test
    fun aDoubleWrittenInFullAndTheTiesBesideItReadAsTheJvmReadsThem() {
        val random = Random(SEED)
        val written = List(DOUBLES) { random.nextDouble() * 10.0.pow(random.nextInt(-MAGNITUDES, MAGNITUDES)) }.flatMap { value ->
            val full = BigDecimal(value)
            val tie = (full + BigDecimal(Math.nextUp(value))).divide(BigDecimal(2))
            listOf(full, tie).flatMap { exact ->
                (SHORTEST..LONGEST).map { exact.round(MathContext(it, RoundingMode.DOWN)).toPlainString() }.filter { '.' in it }
            }
        }
        written.forEach { assertEquals(StepValue.Number(nearest(it)), read(it), it) }
    }

    private companion object {
        const val SEED = 335
        const val DOUBLES = 2000
        const val MAGNITUDES = 12
        const val SHORTEST = 14
        const val LONGEST = 60

        const val DIGITS = "7203685477580931462951413"
        val EXPONENTS = listOf(-40, -23, -22, -5, 0, 3, 22, 23, 40)
    }
}
