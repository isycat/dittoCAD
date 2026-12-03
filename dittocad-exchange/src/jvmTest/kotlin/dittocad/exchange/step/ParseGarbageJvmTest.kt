package dittocad.exchange.step

import dittocad.exchange.Alone
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Parsing a STEP file makes what it keeps of each instance, and little besides: its names and strings are kept once each
 * without a text cut for each time they are written, its numbers are read unboxed, and where each instance lies is
 * kept as two numbers. The RC buggy's parse made 345 MB for its 578 thousand instances, and makes 251 MB (2026-12-03).
 */
@Alone
class ParseGarbageJvmTest {
    private val text = StepExport.writeAssembly(
        "blocks",
        (0 until PARTS).map { index ->
            val solid = Solids.box(Vec3(10.0 + index, 4.0, 2.0), "block$index", Frame.WORLD).orThrow()
            StepPart("Block $index", listOf(StepSolid("block$index", solid)))
        },
        "2026-12-03T00:00:00",
    )

    @Test
    fun parsingAFileMakesLittleBesidesItsInstances() {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        repeat(WARM_UPS) { StepFile.parse(text) }
        val before = threads.currentThreadAllocatedBytes
        val file = StepFile.parse(text)
        val perInstance = (threads.currentThreadAllocatedBytes - before) / file.entities.size
        assertTrue(
            perInstance <= MOST_PER_INSTANCE,
            "parsing made $perInstance bytes for each of the file's ${file.entities.size} instances",
        )
    }

    private companion object {
        const val PARTS = 20
        const val WARM_UPS = 3

        /** Measured 351 bytes, and 478 with each name and string cut from the text and each number boxed. */
        const val MOST_PER_INSTANCE = 400L
    }
}
