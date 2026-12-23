package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CutStart
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a cut begun on a plane that touches a hollow's wall has to begin to open into the hollow. */
class CutStartTest {
    private val block = box(40.0, 40.0, 40.0)
    private val middle = (block.bounds.min + block.bounds.max) * 0.5

    /** A drill of [radius] into the material along x from [at]. */
    private fun drill(at: Vec3, radius: Double) =
        Frame(at, Vec3.Y, Vec3.Z).let { it to Solids.cylinder(radius, 3.0, "drill", it).orThrow() }

    /** The block with a groove round the middle of a bore: a torus's outer half, hollow both ways. */
    private fun grooved(): Body {
        val section = Profile(ProfileLoop.Round(Vec2(RING, 0.0), TUBE))
        val ring = Solids.revolve(section, Frame(middle, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "ring").orThrow()
        return Booleans.subtract(block, ring).orThrow()
    }

    @Test
    fun aDrillFromTheBottomOfAGrooveBeginsOutInTheGroove() {
        val (start, drill) = drill(middle + Vec3.X * (RING + TUBE), 1.0)
        val behind = assertNotNull(CutStart.behind(grooved(), drill, start), "the plane touches the groove's wall")
        assertTrue(behind > TUBE - sqrt(TUBE * TUBE - 1.0), "past what stands over the start")
        assertTrue(behind < 2 * TUBE, "short of the wall across the groove")
    }

    @Test
    fun aDrillFromInsideTheMaterialOrAFlatFaceBeginsWhereItIsDrawn() {
        val (deep, buried) = drill(middle + Vec3.X * (RING + TUBE + 2.0), 1.0)
        assertNull(CutStart.behind(grooved(), buried, deep))
        val (flat, plain) = drill(Vec3(block.bounds.min.x, middle.y, middle.z), 1.0)
        assertNull(CutStart.behind(grooved(), plain, flat))
    }

    private companion object {
        const val RING = 8.0
        const val TUBE = 4.0
    }
}
