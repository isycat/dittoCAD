package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A number of a STEP file reads as the double nearest what is written, however it is written. The parser reckons a
 * number of no more digits than a double holds from those digits, as it scans them, the same on every platform.
 */
class StepNumbersTest {
    private fun read(written: String): StepValue = StepFile.parse(stepOf(written)).entities.getValue(1).attributes().single()

    @Test
    fun aRealReadsAsTheNearestDoubleHoweverItIsWritten() {
        val written = mapOf(
            "0." to 0.0, "1." to 1.0, "-1." to -1.0, "+2.5" to 2.5, "-0.5" to -0.5, "-0.0" to -0.0, "0.E+000" to 0.0, "1.E-07" to 1e-7,
            "1E5" to 1e5, "1e5" to 1e5, "1.e5" to 1e5, "00012.5000" to 12.5, "0.1" to 0.1, "123456789012345.6" to 123456789012345.6,
            "9007199254740992." to 9007199254740992.0, "1.E22" to 1e22, "1.E-22" to 1e-22, "720368547758093.E-22" to 7.20368547758093e-8,
            "-25.4" to -25.4, "0.01905" to 0.01905, "3.141592653589793" to 3.141592653589793, "6.02214076E+23" to 6.02214076e23,
        )
        written.forEach { (text, value) -> assertEquals(StepValue.Number(value), read(text), text) }
    }

    /** Some writers write nineteen digits and more: a double's own value in full, or a number halfway between two doubles. */
    @Test
    fun aRealOfMoreDigitsThanADoubleHoldsReadsAsTheNearestDouble() {
        val written = mapOf(
            "12.69999999999999929" to 12.7,
            "12.70000000000000107" to 12.700000000000001,
            "-25.39999999999999858" to -25.4,
            "0.30000000000000004" to 0.30000000000000004,
            "3.7037036700000004E-5" to 3.7037036700000004E-5,
            "0.1000000000000000055511151231257827" to 0.1,
            "0.000000000000000000000001000000000000000000" to 1e-24,
            "9007199254740993." to 9007199254740992.0,
            "90071992547409930.E-1" to 9007199254740992.0,
            "90071992547409950.E-1" to 9007199254740996.0,
            "9007199254740993.000000000000000000" to 9007199254740992.0,
            "0.33333333333333331483" to 1.0 / 3.0,
            "2.718281828459045090795598298427648842334747314453125" to 2.718281828459045,
        )
        written.forEach { (text, value) -> assertEquals(StepValue.Number(value), read(text), text) }
    }

    @Test
    fun aWholeNumberReadsAsItIsWritten() {
        mapOf(
            "0" to 0L,
            "5" to 5L,
            "-5" to -5L,
            "+5" to 5L,
            "007" to 7L,
            "123456789012345678" to 123456789012345678L,
        ).forEach { (written, value) ->
            assertEquals(StepValue.Integer(value), read(written), written)
        }
        assertEquals(StepValue.Integer(Long.MAX_VALUE), read("9223372036854775807"))
        assertEquals(StepValue.Integer(Long.MIN_VALUE), read("-9223372036854775808"))
    }

    @Test
    fun whatIsNoNumberIsRefusedByItsLine() {
        listOf("1.2.3", "1E", "1.E+", "-", "+", "1.5E5.2", "9223372036854775808", "1E5E5").forEach { written ->
            val refused = assertFailsWith<StepException>(written) { read(written) }
            assertEquals("line 6: '$written' is not a number", refused.message, written)
        }
    }
}

/** A STEP file of one instance, #1, whose one attribute is [written]: on its sixth line. */
internal fun stepOf(written: String): String =
    "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n#1=X($written);\nENDSEC;\nEND-ISO-10303-21;\n"
