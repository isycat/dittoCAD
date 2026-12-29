package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a field keeps of what is typed: a bare number gets its unit written out, alone or beside a length; the rest is kept. */
class DefinitionTest {
    @Test
    fun aBareNumberInALengthFieldIsKeptInMillimetres() {
        listOf("10", "-40", "2.5", ".5", "7.", "1e3", "+3").forEach { typed ->
            assertEquals("$typed mm", definitionOf(" $typed ", Dimension.LENGTH))
        }
    }

    @Test
    fun aBareNumberInAnAngleFieldIsKeptInDegrees() = assertEquals("30 deg", definitionOf("30", Dimension.ANGLE))

    @Test
    fun anythingButABareNumberIsKeptAsTyped() {
        listOf("10 mm", "1 in", "thickness", "thickness / 2", "hole + 1 mm", "-thickness").forEach { typed ->
            assertEquals(typed, definitionOf(typed, Dimension.LENGTH))
        }
    }

    @Test
    fun aSumOfBareNumbersIsTakenInTheFieldsUnit() {
        val sums = listOf(
            "20+4" to ("20 mm + 4 mm" to 24.0),
            "10 * 2" to ("10 mm * 2" to 20.0),
            "-(1 + 2) / 2" to ("-(1 mm + 2 mm) / 2" to -1.5),
        )
        sums.forEach { (typed, kept) ->
            val (written, comes) = kept
            assertEquals(written, definitionOf(typed, Dimension.LENGTH))
            assertEquals(Quantity.length(comes), (expressionCheck(emptyMap(), Dimension.LENGTH)(typed) as? FieldCheck.Valid)?.value, typed)
        }
        assertEquals("20+4", definitionOf("20+4", dimension = null))
        val parameters = mapOf("count" to Quantity.number(3.0))
        assertEquals("count + 1", definitionOf("count + 1", Dimension.LENGTH, parameters), "a count is no length")
    }

    @Test
    fun aBareNumberAddedToALengthIsKeptWithTheLengthsUnit() {
        val parameters = mapOf("thickness" to Quantity.length(20.0), "count" to Quantity.number(3.0))
        assertEquals("thickness + 5 mm", definitionOf("thickness + 5", Dimension.LENGTH, parameters))
        assertEquals("thickness * 2 - 1.5 mm", definitionOf("thickness * 2 - 1.5", dimension = null, parameters))
        assertEquals("count + 1", definitionOf("count + 1", dimension = null, parameters), "a plain number beside a plain number")
        val check = expressionCheck(parameters, Dimension.LENGTH)("thickness + 5")
        assertEquals(FieldCheck.Valid(shown = "25 mm", definition = "thickness + 5 mm", value = Quantity.length(25.0)), check)
    }

    @Test
    fun aFieldWithNoDimensionKeepsABareNumberAsAPlainNumber() = assertEquals("4", definitionOf("4", dimension = null))

    @Test
    fun theCheckShowsWhatABareNumberComesToAndKeepsItWithItsUnit() {
        val check = expressionCheck(emptyMap(), Dimension.LENGTH)("12")
        assertEquals(FieldCheck.Valid(shown = "12 mm", definition = "12 mm", value = Quantity.length(12.0)), check)
    }
}
