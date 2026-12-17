package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A groove's round floor pulled out past its own radius closes the groove: the face is gone and the solid is whole
 * where it ran, as a ring's groove or a rod's notch dragged shut (refused: "a move of one face that closes a curved face
 * up ... is not built").
 */
class GrooveClosedTest {
    /** A 20 × 10 × 10 block, a groove of radius 1 along its top, its axis [depth] below the top. */
    private fun grooved(depth: Double): Body {
        val rod = cylinder(1.0, 30.0, Frame(Vec3(-5.0, 5.0, 10.0 - depth), Vec3.Y, Vec3.Z), "groove")
        return Booleans.subtract(box(20.0, 10.0, 10.0), rod).orThrow()
    }

    @Test
    fun aGroovePulledOutPastItsRadiusIsGoneAndTheBlockWhole() {
        for (depth in listOf(0.0, 0.5)) {
            val body = grooved(depth)
            val floor = body.faces.single { it.surface is Cylinder }
            val moved = Shells.moveFace(body, floor.name, 1.5).orThrow()
            assertTrue(moved.faces.none { it.surface is Cylinder }, "the groove is gone, $depth deep")
            assertEquals(6, moved.faces.size, "the block's six faces")
            assertNear(2000.0, checkedProperties(moved).volume, what = "the whole block")
        }
    }
}
