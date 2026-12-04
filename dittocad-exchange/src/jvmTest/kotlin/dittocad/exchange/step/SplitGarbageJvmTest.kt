package dittocad.exchange.step

import dittocad.exchange.Alone
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opening a STEP file splits it into a file of its own for each solid: every instance the solid is made of is
 * gathered and copied into its file. The instances were gathered as boxed numbers in a set, then copied into a second
 * set and a sorted list, and each was cut from the text before it was written out again: splitting MiniSB took as
 * long as parsing it (2026-11-24). They are now gathered as plain numbers and written straight from the text.
 */
@Alone
class SplitGarbageJvmTest {
    private val parts = (0 until PARTS).map { index ->
        val solid = Solids.box(Vec3(10.0 + index, 4.0, 2.0), "block$index", Frame.WORLD).orThrow()
        StepPart("Block $index", listOf(StepSolid("block$index", solid)))
    }

    @Test
    fun splittingAFileMakesLittleGarbageForEachInstance() {
        val file = StepFile.parse(StepExport.writeAssembly("blocks", parts, "2026-11-24T00:00:00"))
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        repeat(WARM_UPS) { StepSplit.of(file, "blocks") }
        val before = threads.currentThreadAllocatedBytes
        val split = StepSplit.of(file, "blocks")
        val perInstance = (threads.currentThreadAllocatedBytes - before) / file.entities.size
        assertTrue(split.size == PARTS, "a file for each block: ${split.size}")
        assertTrue(
            perInstance <= MOST_PER_INSTANCE,
            "splitting made $perInstance bytes for each of the file's ${file.entities.size} instances",
        )
    }

    private companion object {
        const val PARTS = 20
        const val WARM_UPS = 3

        /**
         * Measured 465 bytes with the instances gathered as plain numbers, 645 with them boxed. With each instance's
         * values read from the file's text when asked rather than held parsed (2026-12-03), 515 before and 593 after on
         * the same machine: the few instances the split reads values of are read anew, and the file holds 150 MB less on
         * the RC buggy (ParsedHeldJvmTest).
         */
        const val MOST_PER_INSTANCE = 640L
    }
}
