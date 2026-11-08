package dittocad.ui

import dittocad.code.units.Dimension
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a field keeps of what is typed: a bare number gets the field's unit written out; anything else is kept as typed. */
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
        listOf("10 mm", "1 in", "thickness", "thickness / 2", "hole + 1 mm", "10 + 5", "-thickness").forEach { typed ->
            assertEquals(typed, definitionOf(typed, Dimension.LENGTH))
        }
    }

    @Test
    fun aFieldWithNoDimensionKeepsABareNumberAsAPlainNumber() = assertEquals("4", definitionOf("4", dimension = null))

    @Test
    fun theCheckShowsWhatABareNumberComesToAndKeepsItWithItsUnit() {
        val check = expressionCheck(emptyMap(), Dimension.LENGTH)("12")
        assertEquals(FieldCheck.Valid(shown = "12 mm", definition = "12 mm"), check)
    }
}
