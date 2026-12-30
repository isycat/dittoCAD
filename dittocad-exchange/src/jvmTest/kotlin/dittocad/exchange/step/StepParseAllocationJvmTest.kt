package dittocad.exchange.step

import dittocad.exchange.Alone
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Validating STEP parameters without allocating [StepValue] trees during [StepFile.parse] keeps parse allocations far
 * below the former 351 bytes/instance.
 */
@Alone
class StepParseAllocationJvmTest {
    private val text = StepExport.writeAssembly(
        "blocks",
        (0 until PARTS).map { index ->
            val solid = Solids.box(Vec3(10.0 + index, 4.0, 2.0), "block$index", Frame.WORLD).orThrow()
            StepPart("Block $index", listOf(StepSolid("block$index", solid)))
        },
        "2026-12-29T00:00:00",
    )

    @Test
    fun parsingAllocatesOnlyEntityShellsAndIndexEntries() {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        repeat(WARM_UPS) { StepFile.parse(text) }
        val before = threads.currentThreadAllocatedBytes
        val file = StepFile.parse(text)
        val perInstance = (threads.currentThreadAllocatedBytes - before) / file.entities.size
        assertTrue(
            perInstance <= MOST_PER_INSTANCE,
            "parsing allocated $perInstance bytes per instance across ${file.entities.size} instances",
        )
    }

    private companion object {
        const val PARTS = 20
        const val WARM_UPS = 3
        const val MOST_PER_INSTANCE = 160L
    }
}
