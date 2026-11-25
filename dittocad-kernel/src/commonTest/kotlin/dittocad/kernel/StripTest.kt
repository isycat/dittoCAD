package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Strip
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertNull

/** A strip is a face of four edges that runs between two faces, each end on a plane of its own. */
class StripTest {
    @Test
    fun aFaceThatIsNoStripIsNone() {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val rimmed = Blends.fillet(block, block.faces.single { it.name == FaceName("block.top") }.edges, 1.0, "rim").orThrow()
        assertNull(Strip.of(rimmed.faces.single { it.name == FaceName("block.top") }, Tolerance.DEFAULT), "four edges, all rails")
        assertNull(Strip.of(box(10.0, 10.0, 10.0).faces.first(), Tolerance.DEFAULT), "four straight edges, none on a plane of its own")
    }
}
