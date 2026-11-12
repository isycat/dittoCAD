package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Reading an assembly visits every instance of its file once, to index them by type, whatever the readers ask of it:
 * its uses, its styles, its solids and its embedded document. Each used to scan the whole file again for every type it
 * wanted, a third of the time the wabeco file took to open.
 */
class WholeFileScansTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()

    @Test
    fun anAssemblyIsReadInOneScanOfItsFile() {
        val text = StepExport.writeAssembly(
            "stand",
            listOf(
                StepPart("Base", listOf(StepSolid("base", block, Colour(1, 2, 3)))),
                StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y))),
            ),
            "2026-11-12T00:00:00",
        )
        val file = StepFile.parse(text)
        usesOf(file)
        StepStyles.stylings(file)
        StepStyles.of(file)
        EmbeddedDocument.read(file)
        file.lastId
        assertEquals(1, file.scans, "every instance visited once")
    }
}
