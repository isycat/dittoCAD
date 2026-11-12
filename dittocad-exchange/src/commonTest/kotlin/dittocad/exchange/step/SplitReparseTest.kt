package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A file split into its solids is parsed once: each solid's own file is read from the instances already parsed, once
 * for each of its uses, as the whole file opens. Each used to be written out as text and parsed again, as much work as
 * parsing the whole file over. Read again later, as on undo, it is parsed, and reads the same.
 */
@OptIn(ExperimentalAtomicApi::class)
class SplitReparseTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    @Test
    fun eachUseOfASplitFileReadsWithoutParsingAgain() {
        val text = StepExport.writeAssembly(
            "stand",
            listOf(
                StepPart("Base", listOf(StepSolid("base", base))),
                StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y))),
            ),
            "2026-11-12T00:00:00",
        )
        val before = StepFile.parsed.load()
        val uses = StepSplit.of(text, "stand")
        assertEquals(3, uses.size)
        val read = uses.map { StepImport.read(it.step).single() }
        assertEquals(1, StepFile.parsed.load() - before, "the whole file, once")
        val again = uses.map { StepImport.read(it.step).single() }
        assertEquals(1 + uses.size, StepFile.parsed.load() - before, "read again, each is parsed")
        assertEquals(read.map { it.name }, again.map { it.name })
        assertEquals(read.map { MassProperties.of(it.body).volume }, again.map { MassProperties.of(it.body).volume })
        assertEquals(read.map { it.body.faces.map { face -> face.name } }, again.map { it.body.faces.map { face -> face.name } })
    }
}
