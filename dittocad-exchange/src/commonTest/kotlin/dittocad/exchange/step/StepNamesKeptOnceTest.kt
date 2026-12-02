package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A file writes the same names, enumerations and texts over and over: each read is kept once a stretch of the file, not
 * once an instance, and a list of values keeps no room past its values. Reading the RC buggy's front suspension held a
 * type name, an empty text and a list of ten places for every instance.
 */
class StepNamesKeptOnceTest {
    private val file = StepFile.parse(
        "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n" +
            (1..COUNT).joinToString("\n") { "#$it=ORIENTED_EDGE('',*,*,#${it + 1},.T.);" } +
            "\nENDSEC;\nEND-ISO-10303-21;\n",
    )

    @Test
    fun aNameAnEnumerationAndATextReadOverAndOverAreKeptOnce() {
        val (first, second) = file.entities.getValue(1) to file.entities.getValue(COUNT)
        assertSame(first.type, second.type, "the type name kept once")
        assertSame(first.attributes()[0], second.attributes()[0], "the empty text kept once")
        assertSame(first.attributes()[4], second.attributes()[4], "the enumeration kept once")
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
