package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertEquals

/** A name with accents reads exactly, whichever escape a file spells them with, and as plain UTF-8 (regression case 336). */
class AccentedNamesTest {
    private fun read(written: String): StepValue = StepFile.parse(stepOf(written)).entities.getValue(1).attributes().single()

    @Test
    fun eachEscapeFormReadsTheSameName() {
        // É is U+00C9 and Ø is U+00D8; \S\ adds 128 to the character after it, so \S\I is É and \S\X is Ø.
        listOf(
            "'\\X2\\00C9\\X0\\crou'" to "Écrou",
            "'\\X\\C9crou'" to "Écrou",
            "'\\S\\Icrou'" to "Écrou",
            "'Colonne \\X2\\00D8\\X0\\35'" to "Colonne Ø35",
            "'Colonne \\X\\D835'" to "Colonne Ø35",
            "'Colonne \\S\\X35'" to "Colonne Ø35",
        ).forEach { (written, name) -> assertEquals(StepValue.Text(name), read(written), written) }
    }

    @Test
    fun aNameWrittenInPlainUtf8ComesThroughAsItIs() {
        assertEquals(StepValue.Text("Écrou"), read("'Écrou'"))
        assertEquals(StepValue.Text("Colonne Ø35"), read("'Colonne Ø35'"))
    }
}
