package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block's foot chamfered all round, pressed up past a hole through the block (regression case 632: the door stop's bottom
 * drags down but not up, once it reaches the magnet's bore). The chamfers are all that keep the walls from running on
 * along the move, so they come off, the foot goes by its slab and they are cut again at the width they had: a chamfer
 * carried with its face keeps its width (owner, 2026-11-18). The hole opens into the foot as a channel, parting the
 * foot and the chamfers at its ends in two.
 */
class ChamferedFootPressTest {
    private val tolerance = Tolerance.DEFAULT
    private val hole = cylinder(RADIUS, LENGTH + 2.0, Frame(Vec3(-1.0, WIDTH / 2, AXIS), Vec3.Y, Vec3.Z), "hole")

    private fun foot(body: Body) = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.bottom"), FaceName("box.side$it")) }

    /** The block from [bottom] up, its foot chamfered [CHAMFER] after the hole is cut. */
    private fun block(bottom: Double): Body {
        val drilled = Booleans.subtract(box(LENGTH, WIDTH, HEIGHT - bottom, Vec3(0.0, 0.0, bottom)), hole).orThrow()
        return Blends.chamfer(drilled, foot(drilled), CHAMFER, "c").orThrow()
    }

    @Test
    fun aChamferedFootPressedUpPastAHoleKeepsItsChamfersAndOpensTheHole() {
        val body = block(0.0)
        val chamfers = body.faces.map { it.name }.filter { it.value.startsWith("c") }.toSet()
        val moved = Shells.moveFace(body, FaceName("box.bottom"), -PRESS).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message })
        val made = block(PRESS)
        assertNear(checkedProperties(made).volume, checkedProperties(moved).volume, what = "the block made from $PRESS up")
        assertEquals(made.faces.size, moved.faces.size, "faces")
        val names = moved.faces.map { it.name }
        assertEquals(names.size, names.toSet().size, "every face its own name: $names")
        assertTrue(chamfers.all { chamfer -> moved.faces.any { chamfer in it.origins } }, "each chamfer goes on: $names")
    }

    private companion object {
        const val LENGTH = 40.0
        const val WIDTH = 30.0
        const val HEIGHT = 20.0
        const val RADIUS = 4.0
        const val AXIS = 8.0
        const val CHAMFER = 1.0
        const val PRESS = 6.0
    }
}
