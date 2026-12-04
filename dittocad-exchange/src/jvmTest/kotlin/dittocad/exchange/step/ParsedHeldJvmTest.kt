package dittocad.exchange.step

import dittocad.exchange.Alone
import java.lang.management.ManagementFactory
import javax.management.ObjectName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file read keeps each instance as where its text lies and its types, its values read from the text when asked:
 * kept parsed, the RC buggy's instances held 188 MB of the 554 MB its opening peaked at, beside the solids read from
 * them (2026-12-03), about 300 bytes an instance.
 */
@Alone
class ParsedHeldJvmTest {
    private val text = "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n" +
        (1..COUNT).joinToString("\n") { "#$it=CARTESIAN_POINT('',(${it * 0.5},${it * 0.25},-$it.125));" } +
        "\nENDSEC;\nEND-ISO-10303-21;\n"

    /** The bytes every object reached holds: the heap's live total, by a full collection's count of it. */
    private fun live(): Long {
        val histogram = ManagementFactory.getPlatformMBeanServer().invoke(
            ObjectName("com.sun.management:type=DiagnosticCommand"),
            "gcClassHistogram",
            arrayOf<Any>(arrayOf<String>()),
            arrayOf("[Ljava.lang.String;"),
        ) as String
        return histogram.lines().last { "Total" in it }.trim().split(Regex("\\s+"))[2].toLong()
    }

    @Test
    fun aFileReadKeepsNoParsedValues() {
        val before = live()
        val file = StepFile.parse(text)
        val held = live() - before
        val perInstance = held / COUNT
        assertEquals(COUNT, file.entities.size)
        assertTrue(perInstance <= MOST_PER_INSTANCE, "$perInstance bytes held for each of $COUNT instances read")
        val point = file.entities.getValue(COUNT / 2)
        assertEquals(StepValue.Number(COUNT / 4 * 1.0), (point.attributes()[1] as StepValue.Items).values[0], "read when asked")
        assertTrue(point.has("CARTESIAN_POINT"))
    }

    private companion object {
        const val COUNT = 200_000

        /**
         * An instance (32 bytes), its place in the table by id and among its type's (8), without the file's text, which is
         * kept anyway. Kept parsed it was 290.
         */
        const val MOST_PER_INSTANCE = 64L
    }
}
