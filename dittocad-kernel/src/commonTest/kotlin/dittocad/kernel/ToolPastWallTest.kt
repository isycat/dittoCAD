package dittocad.kernel

import dittocad.kernel.blend.lessPast
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A fillet's cutting tool trimmed by a wall at the end of its edge: whole, in part, or away altogether. */
class ToolPastWallTest {
    private val tool = Solids.box(Vec3(2.0, 2.0, 2.0), "tool").orThrow()

    private fun Body.lessPastWallAt(z: Double): Body =
        lessPast(Plane(Frame.fromZ(Vec3(0.0, 0.0, z), Vec3.Z)), Vec3.Z, "past", Tolerance.DEFAULT)

    @Test
    fun aToolClearOfTheWallIsKeptAsItIs() = assertSame(tool, tool.lessPastWallAt(-1.0))

    @Test
    fun aToolAcrossTheWallKeepsWhatLiesBeforeIt() {
        assertEquals(2.0 * 2.0 * 1.5, tool.lessPastWallAt(0.5).properties.volume, 1e-9)
    }

    @Test
    fun aToolAllPastTheWallIsLeftEmpty() = assertTrue(tool.lessPastWallAt(3.0).isEmpty)
}
