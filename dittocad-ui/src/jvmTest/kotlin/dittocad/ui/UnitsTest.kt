package dittocad.ui

import dittocad.numbers.LengthUnit
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lengths are shown and typed in one unit, chosen in one place, so another unit is a change there and not a rewrite. */
class UnitsTest {
    @Test
    fun nothingButUnitsAssumesTheUnitLengthsAreShownIn() {
        val sources = File("src/commonMain/kotlin/dittocad/ui").listFiles { file ->
            file.extension == "kt" && file.name != "Units.kt"
        }.orEmpty()
        assertTrue(sources.isNotEmpty())
        val assumed = Regex("""Notation\.DEFAULT|Notation\.ON_MODEL|MeasureUnit\.MILLIMETRE|LengthUnit\.MILLIMETRE|"mm"""")
        val found = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { line, text -> if (assumed.containsMatchIn(text)) "${file.name}:${line + 1}" else null }
        }
        assertEquals(emptyList(), found, "these assume the unit instead of asking Units")
    }

    @Test
    fun aBareNumberIsTakenInTheUnitLengthsAreShownIn() {
        assertEquals("10 ${Units.length.symbol}", definitionOf("10", dittocad.code.units.Dimension.LENGTH))
        assertEquals(LengthUnit.MILLIMETRE, Units.length, "millimetres until a part chooses its own unit")
    }
}
