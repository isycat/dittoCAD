package dittocad.exchange.step

import dittocad.exchange.Tasks
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A split hands its solids' own files to its tasks as one piece of work each, which share nothing, so a platform with
 * threads writes them side by side; the uses come back the same, in the same order, however the work was run.
 */
class SplitTasksTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    /** Runs the work last first, counting the pieces it is given. */
    private class Backwards : Tasks {
        val pieces = mutableListOf<Int>()

        override fun <T> all(work: List<() -> T>): List<T> {
            pieces += work.size
            return work.indices.reversed().map { it to work[it]() }.sortedBy { it.first }.map { it.second }
        }
    }

    @Test
    fun eachSolidIsOnePieceOfWorkAndTheUsesComeBackTheSame() {
        val text = StepExport.writeAssembly(
            "stand",
            listOf(
                StepPart("Base", listOf(StepSolid("base", base))),
                StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y))),
            ),
            "2026-11-12T00:00:00",
        )
        val tasks = Backwards()
        val split = StepSplit.of(text, "stand", tasks)
        assertEquals(listOf(2), tasks.pieces, "one piece of work for each of the two solids, in one go")
        val plain = StepSplit.of(text, "stand")
        assertEquals(plain.map { Triple(it.name, it.step, it.placing) }, split.map { Triple(it.name, it.step, it.placing) })
    }
}
