package dittocad.exchange.step

import kotlin.test.Test
import kotlin.test.assertEquals

/** The instances one refers to are read off its text, past a `#` written in a string, a binary or a comment. */
class ReferencesReadTest {
    private val file = StepFile.parse(
        "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n" +
            "#1=THING('it''s #9',(#2,#3),\"0F#7\" /* #8 */,TYPED(#4),$,*);\n" +
            "#2=(A(#3) B('#6',#4));\n#3=C();\n#4=D();\n" +
            "ENDSEC;\nEND-ISO-10303-21;\n",
    )

    private fun referred(id: Int): List<Int> = ArrayList<Int>().also { found -> file.entities.getValue(id).eachReference { found.add(it) } }

    @Test
    fun referencesAreReadPastStringsBinariesAndComments() {
        assertEquals(listOf(2, 3, 4), referred(1))
        assertEquals(listOf(3, 4), referred(2))
        assertEquals(emptyList(), referred(3))
    }

    @Test
    fun anInstanceMadeOfValuesGivesItsReferencesToo() {
        val made =
            StepEntity(
                5,
                mapOf("E" to listOf(StepValue.Items(listOf(StepValue.Reference(1))), StepValue.Typed("T", StepValue.Reference(2)))),
            )
        assertEquals(listOf(1, 2), ArrayList<Int>().also { made.eachReference { id -> it.add(id) } })
    }
}
