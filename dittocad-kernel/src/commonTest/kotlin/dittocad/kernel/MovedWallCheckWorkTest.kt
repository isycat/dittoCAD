package dittocad.kernel

import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Moving the round wall of a round plate of holes checks what the move made and nothing else: the rim, whose box holds
 * every hole, is asked only about the faces along it, and the moved body is the plate's with the faces the move made in
 * place of those it replaced, what the plate had looked up carried. Counted in edges sought through faces and points
 * looked at along them, and in faces made, the same however many holes.
 */
class MovedWallCheckWorkTest {
    @Test
    fun movingARoundPlatesWallChecksTheSameWorkHoweverManyHoles() {
        val work = listOf(HOLES, 4 * HOLES).map { holes ->
            val plate = plate(holes)
            val wall = plate.faces.first { (it.surface as? Cylinder)?.radius == RADIUS }.name
            val pierced = CheckWork.pierced
            val sides = CheckWork.sides
            val moved = Shells.moveFace(plate, wall, OUT).orThrow()
            val made = moved.descent?.added.orEmpty()
            assertEquals(plate.faces.size, moved.faces.size, "no face added or cut")
            assertTrue(moved.faces.filter { it.name == wall }.all { (it.surface as Cylinder).radius == RADIUS + OUT }, "the wall moved out")
            Triple(CheckWork.pierced - pierced, CheckWork.sides - sides, made.size)
        }
        assertEquals(work[0], work[1], "the same work however many holes: $work")
        assertEquals(MADE, work[0].third, "the wall and the two faces its rim bounds made, the rest kept: $work")
    }

    private fun plate(holes: Int): Body {
        val side = sqrt(holes.toDouble()).toInt()
        val loops = (0 until holes).map {
            ProfileLoop.Round(Vec2(-SPAN / 2 + (it % side) * SPAN / side, -SPAN / 2 + (it / side) * SPAN / side), 1.0)
        }
        return Solids.extrude(Profile(ProfileLoop.Round(Vec2(0.0, 0.0), RADIUS), loops), Frame.WORLD, 10.0, "plate").orThrow()
    }

    private companion object {
        const val RADIUS = 90.0
        const val SPAN = 100.0
        const val HOLES = 16
        const val OUT = 0.2
        const val MADE = 3
    }
}
