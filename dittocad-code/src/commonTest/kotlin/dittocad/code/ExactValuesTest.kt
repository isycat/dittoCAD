package dittocad.code

import dittocad.code.units.Dimension
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.numbers.Order
import dittocad.numbers.Rational
import dittocad.numbers.Real
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Expressions evaluated exactly: decimal literals, exact units, rational arithmetic, roots, π and trigonometry. */
class ExactValuesTest {
    private fun exactly(text: String, values: Map<String, ExactQuantity> = emptyMap()) =
        parseMaths(text).valueOrNull()!!.exactly(values::get)

    private fun millimetres(text: String) = Real.of(Rational.parseOrNull(text)!!)

    private fun assertExactly(expected: Real, dimension: Dimension, text: String, values: Map<String, ExactQuantity> = emptyMap()) {
        val value = assertNotNull(exactly(text, values), "$text has an exact value")
        assertEquals(dimension, value.dimension, text)
        assertEquals(Order.Equal, value.value.compare(expected), "$text is ${value.value}, not $expected")
    }

    @Test
    fun decimalsAndUnitsAreExactAndArithmeticStaysSo() {
        assertExactly(millimetres("0.3"), Dimension.LENGTH, "0.1 mm + 0.2 mm")
        assertExactly(millimetres("25.4"), Dimension.LENGTH, "1 in")
        assertExactly(Real.of(Rational.of(127L, 15L)), Dimension.LENGTH, "1 in / 3")
        assertExactly(millimetres("200"), Dimension.AREA, "10 mm * 20 mm")
        val width = mapOf("width" to ExactQuantity(millimetres("40"), Dimension.LENGTH))
        assertExactly(Real.of(Rational.of(40L, 3L)), Dimension.LENGTH, "width / 3", width)
        assertEquals("13.3333 mm", exactly("width / 3", width)?.written(Notation.DEFAULT))
        assertEquals("0.5 in", exactly("12.7 mm")?.written(Notation(lengthUnit = LengthUnit.INCH)))
    }

    @Test
    fun rootsPiAndTrigonometryStayExact() {
        assertExactly(millimetres("5"), Dimension.LENGTH, "10 mm * sin(30 deg)")
        assertExactly(millimetres("5"), Dimension.LENGTH, "hypot(3 mm, 4 mm)")
        assertExactly(Real.of(2L).sqrt(), Dimension.LENGTH, "sqrt(2 mm * 1 mm)")
        assertExactly(Real.PI / Real.of(4L), Dimension.ANGLE, "atan2(1 mm, 1 mm)")
        assertExactly(Real.PI / Real.of(3L), Dimension.ANGLE, "acos(0.5)")
        assertExactly(Real.of(8L), Dimension.NONE, "pow(2, 3)")
        assertExactly(Real.of(2L), Dimension.NONE, "round(2.5)")
        assertExactly(Real.of(-3L), Dimension.NONE, "floor(-2.5)")
        assertExactly(millimetres("3"), Dimension.LENGTH, "min(3 mm, 4 mm)")
    }

    @Test
    fun whatHasNoExactValueHereIsLeftToTheDoubles() {
        listOf("exp(1)", "ln(2)", "cbrt(27)", "1 mm / 0", "1 mm + 1 deg", "unknown + 1 mm", "E").forEach { text ->
            assertNull(exactly(text), "$text has no exact value here")
        }
    }
}
