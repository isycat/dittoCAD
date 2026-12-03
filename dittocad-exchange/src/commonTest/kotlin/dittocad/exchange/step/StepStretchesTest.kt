package dittocad.exchange.step

import dittocad.kernel.Tasks
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A file's instances are read in stretches, handed to the tasks together as work that shares nothing, so a platform
 * with threads reads them side by side; the file reads as it does from end to end, whatever lies where a stretch begins.
 */
class StepStretchesTest {
    /** Runs the work last first, counting the pieces it is given. */
    private class Backwards : Tasks {
        val pieces = mutableListOf<Int>()

        override fun <T> all(work: List<() -> T>): List<T> {
            pieces += work.size
            return work.indices.reversed().map { it to work[it]() }.sortedBy { it.first }.map { it.second }
        }
    }

    private fun fileOf(data: String): String =
        "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n$data\nENDSEC;\nEND-ISO-10303-21;\n"

    private fun points(ids: IntRange): List<String> = ids.map { "#$it=CARTESIAN_POINT('',($it.,0.5,-2.E-3));" }

    /** Each instance of [file] as the file writes it, in the order they are held. */
    private fun written(file: StepFile): List<String> = file.entities.values.map(file::source)

    @Test
    fun aLongFileIsReadInStretchesHandedOverTogether() {
        val lines = points(1..LONG)
        val text = fileOf(lines.joinToString("\n"))
        val tasks = Backwards()
        val file = StepFile.parse(text, tasks)
        assertEquals(listOf(text.length / StepFile.STRETCH + 1), tasks.pieces, "one piece of work to each stretch of the file, in one go")
        assertEquals(lines, written(file))
        assertEquals((1..LONG).toList(), file.entities.keys.toList())
        assertEquals(listOf(StepValue.Number(LONG.toDouble()), StepValue.Number(0.5), StepValue.Number(-2e-3)), pointOf(file, LONG))
    }

    @OptIn(ExperimentalAtomicApi::class)
    @Test
    fun aFileReadInStretchesCountsAsParsedOnce() {
        val text = fileOf(points(1..LONG).joinToString("\n"))
        val before = StepFile.parsed.load()
        StepFile.parse(text, Backwards())
        assertEquals(1, StepFile.parsed.load() - before)
    }

    /** A string and a comment whose lines look like instances lie across the starts of several stretches. */
    @Test
    fun whatLooksLikeAnInstanceInsideAStringOrACommentIsNotOne() {
        val decoys = List(DECOYS) { "#77=DECOY(5);" }.joinToString("\n", prefix = "\n", postfix = "\n")
        val held = "#$HOLDER=DESCRIPTIVE_REPRESENTATION_ITEM('held','$decoys');"
        val after = HOLDER + 1..HOLDER + SHORT
        val text = fileOf((points(1..SHORT) + held).joinToString("\n") + "\n/*$decoys*/\n" + points(after).joinToString("\n"))
        val tasks = Backwards()
        val file = StepFile.parse(text, tasks)
        assertEquals(1, tasks.pieces.size)
        assertEquals(points(1..SHORT) + held + points(after), written(file))
        // The string's line breaks are the file's (WrappedStringTest): it reads as its decoys on one line.
        assertEquals(StepValue.Text(decoys.replace("\n", "")), file.entities.getValue(HOLDER).attributes().last())
    }

    @Test
    fun aLineThatGoesOnAnInstanceIsNotTheStartOfOne() {
        val wrapped = (1..LONG).map { "#$it=EDGE_LOOP('',(#${it + 1},\n#${it + 2},\n#${it + 3}));" }
        val file = StepFile.parse(fileOf(wrapped.joinToString("\n")), Backwards())
        assertEquals(wrapped, written(file))
    }

    @Test
    fun whatFollowsTheEndOfTheDataIsNotRead() {
        val text = fileOf(points(1..SHORT).joinToString("\n") + "\nENDSEC;\nDATA;\n" + points(1..LONG).joinToString("\n") { "$it broken" })
        assertEquals(points(1..SHORT), written(StepFile.parse(text, Backwards())))
    }

    @Test
    fun theFirstThingThatCannotBeReadIsRefusedByItsLineWhereverItsStretchLies() {
        val lines = points(1..LONG).mapIndexed { index, line -> if (index + 1 in BROKEN) line.replace("0.5", "1.2.3") else line }
        val refused = assertFailsWith<StepException> { StepFile.parse(fileOf(lines.joinToString("\n")), Backwards()) }
        assertEquals("line ${BROKEN.first() + HEADER_LINES}: '1.2.3' is not a number", refused.message)
    }

    @Test
    fun aFileThatEndsWithoutItsEndIsRefusedAtItsLastLine() {
        val text = fileOf(points(1..LONG).joinToString("\n")).substringBefore("\nENDSEC;\nEND-ISO")
        val refused = assertFailsWith<StepException> { StepFile.parse(text, Backwards()) }
        assertEquals("line ${LONG + HEADER_LINES}: expected '#'", refused.message)
    }

    /**
     * Instances numbered out of order, across stretches, are found by number and listed by type in the order of their
     * numbers, as are those numbered far apart; one numbered twice is the later.
     */
    @Test
    fun instancesAreFoundByNumberHoweverTheFileNumbersThem() {
        val backwards = StepFile.parse(fileOf(points(1..LONG).reversed().joinToString("\n")), Backwards())
        assertEquals((1..LONG).toList(), backwards.ofType("CARTESIAN_POINT").map { it.id })
        assertEquals(listOf(StepValue.Number(7.0), StepValue.Number(0.5), StepValue.Number(-2e-3)), pointOf(backwards, 7))
        assertEquals(LONG, backwards.lastId)
        assertEquals(1, backwards.scans, "indexed as it was read")
        val apart = StepFile.parse(fileOf((points(1..SHORT) + points(LONG * LONG..LONG * LONG)).joinToString("\n")), Backwards())
        assertEquals(SHORT + 1, apart.entities.size)
        assertEquals(LONG * LONG, apart.lastId)
        assertEquals(listOf(1, 2, LONG * LONG), apart.ofType("CARTESIAN_POINT").map { it.id }.filter { it <= 2 || it > SHORT })
        val twice = StepFile.parse(fileOf((points(1..SHORT) + "#5=VERTEX_POINT('',#1);").joinToString("\n")), Backwards())
        assertEquals(SHORT, twice.entities.size)
        assertEquals("VERTEX_POINT", twice.entities.getValue(5).type)
        assertEquals(SHORT - 1, twice.ofType("CARTESIAN_POINT").size)
    }

    private fun pointOf(file: StepFile, id: Int): List<StepValue> =
        (file.entities.getValue(id).attributes().last() as StepValue.Items).values

    private companion object {
        /** Instances enough for a file of several stretches, and too few for one. */
        const val LONG = 30_000
        const val SHORT = 3_000

        /** The instance that holds the string of decoys, and how many lines the string and the comment each have: three stretches' worth. */
        const val HOLDER = 9_000
        const val DECOYS = 60_000

        /** The instances that cannot be read, each in a stretch of its own. */
        val BROKEN = listOf(14_000, 22_000, 29_000)

        /** The lines of the file before its first instance. */
        const val HEADER_LINES = 5
    }
}
