package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A cone that chamfers one upright corner of a block down to a groove round that corner, drafted steep about the block's top. */
class DraftedConeRunsOnTest {
    private val whole = box(SIZE, SIZE, HEIGHT, Vec3(-SIZE / 2, -SIZE / 2, 0.0))

    // A groove round the corner, its top above the chamfer's foot: the chamfer ends at it.
    private val groove = Booleans.subtract(
        box(REACH, REACH, GROOVE, Vec3(SIZE / 2 - REACH + 1, SIZE / 2 - REACH + 1, HEIGHT - 2 * GROOVE), "groove"),
        box(REACH, REACH, HEIGHT, Vec3(SIZE / 2 - REACH - DEPTH, SIZE / 2 - REACH - DEPTH, 0.0), "core"),
    ).orThrow()
    private val block = Booleans.subtract(whole, groove).orThrow()
    private val corner = box(REACH, REACH, HEIGHT + 2, Vec3(SIZE / 2 - REACH + 1, SIZE / 2 - REACH + 1, -1.0), "corner")

    /** The block with its corner cut back to a cone about the block's middle, [rim] wide at the top and [slope] wider each unit down. */
    private fun cutBackTo(rim: Double, slope: Double): Body {
        val cone = Cone(Frame.WORLD, rim + HEIGHT * slope, -slope)
        val within = checkNotNull(coneSolid(cone, block.bounds, SIZE, "cone", Tolerance.DEFAULT))
        return Booleans.subtract(block, Booleans.subtract(corner, within).orThrow()).orThrow()
    }

    /** The steep cone leaves the groove the chamfer ended at behind: it runs on down the corner and comes out of the block's bottom. */
    @Test
    fun aCornerChamferConeDraftedSteepRunsOnDownTheCorner() {
        val body = cutBackTo(RIM, 1.0)
        val chamfer = body.faces.single { it.surface is Cone }
        val neutral = Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y)
        val drafted = Shells.draft(body, setOf(chamfer.name), ANGLE, neutral).orThrow()
        val wanted = cutBackTo(RIM, tan(ANGLE))
        assertNear(checkedProperties(wanted).volume, checkedProperties(drafted).volume, 1e-9, "all outside the steep cone cut away:")
        assertEquals(wanted.faces.size, drafted.faces.size, "the cone, and the faces the block had")
    }

    private companion object {
        const val SIZE = 20.0
        const val HEIGHT = 10.0
        const val REACH = 8.0
        const val GROOVE = 2.0
        const val DEPTH = 1.0
        const val RIM = 12.0
        const val ANGLE = PI / 60
    }
}
