package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A file writes the same names over and over: a type name read is kept once a stretch of the file, not once an
 * instance, and a list of values keeps no room past its values. Reading the RC buggy's front suspension held a
 * type name, an empty text and a list of ten places for every instance.
 */
class StepNamesKeptOnceTest {
    private val file = StepFile.parse(
        "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n" +
            (1..COUNT).joinToString("\n") { "#$it=ORIENTED_EDGE('',*,*,#${it + 1},.T.);" } +
            "\nENDSEC;\nEND-ISO-10303-21;\n",
    )

    @Test
    fun aTypeNameReadOverAndOverIsKeptOnce() {
        val (first, second) = file.entities.getValue(1) to file.entities.getValue(COUNT)
        assertSame(first.type, second.type, "the type name kept once")
        // The values are read from the text when asked, and kept by none: ParsedHeldJvmTest.
        assertEquals(first.attributes()[4], second.attributes()[4], "the same enumeration read")
    }

    @Test
    fun anEmptyListOfValuesIsTheOneEmptyList() {
        val empty = StepFile.parse(
            "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n#1=EMPTY_THING();\nENDSEC;\nEND-ISO-10303-21;\n",
        )
        assertSame(emptyList(), empty.entities.getValue(1).attributes(), "no list made for no values")
        assertTrue(file.entities.size == COUNT)
    }

    private companion object {
        const val COUNT = 50
    }
}
