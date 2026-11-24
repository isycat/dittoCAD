package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every typed value is sized by one rule, in [ValueBox], and laid out with its label by one row, [ValueRow]: no other file sizes a value's box itself, by the widest or narrowest a value goes.
 */
class ValueRowsShareOneLayoutTest {
    @Test
    fun noRowSizesItsValueItself() {
        val sources = File("src/commonMain/kotlin/dittocad/ui").walk().filter { it.extension == "kt" }
        val sizing = sources.filter { it.name !in SHARED }.filter { file ->
            file.readText().let { "VALUE_MOST" in it || "VALUE_LEAST" in it }
        }.map { it.name }.toList()
        assertEquals(emptyList(), sizing)
    }

    private companion object {
        // Where the one row and the one box are.
        val SHARED = setOf("Fields.kt", "ValueEdit.kt")
    }
}
