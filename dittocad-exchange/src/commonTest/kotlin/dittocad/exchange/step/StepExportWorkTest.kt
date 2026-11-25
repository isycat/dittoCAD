package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/** What writing a solid costs: a solid of one shell is written without integrating its volume. */
class StepExportWorkTest {
    @Test
    fun aSolidOfOneShellIsWrittenWithoutMeasuringItsFaces() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "F1").orThrow()
        val rounded = Blends.fillet(box, Blends.edgesBetween(box, FaceName("F1.top"), FaceName("F1.side0")), 3.0, "F2").orThrow()
        val before = facesMeasured
        StepExport.write("block", listOf(StepSolid("block", rounded)), "")
        assertEquals(before, facesMeasured, "no face's volume integral worked out")
    }
}
