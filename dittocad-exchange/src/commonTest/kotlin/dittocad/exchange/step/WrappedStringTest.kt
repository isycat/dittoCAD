package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A line break inside a string is where the writer wrapped the file's line, never part of the string: the RC buggy's
 * file names "Difi ház_1:1" across two lines, and its parts read with a line break in their names (regression case
 * 572). A break the string holds is written as a control directive and kept.
 */
class WrappedStringTest {
    private fun read(written: String): StepValue = StepFile.parse(stepOf(written)).entities.getValue(1).attributes().single()

    @Test
    fun aStringWrappedAcrossLinesReadsAsOneLine() {
        assertEquals(StepValue.Text("Difi ház_1:1"), read("'Difi h\\X\\E1z_1\r\n:1'"))
        assertEquals(StepValue.Text("Difi ház_1:1"), read("'Difi h\\X\\E1z_1\n:1'"))
        assertEquals(StepValue.Text("it's:1"), read("'it''s\n:1'"))
        assertEquals(StepValue.Text("two\nlines"), read("'two\\X2\\000A\\X0\\lines'"))
    }
}
