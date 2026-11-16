package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Shells
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * Report 410, the Wabeco assembly's "Boitier" (face88): a chamfer with a hole bored through it, the hole's wall in two
 * halves as a file writes it. Moving the chamfer cuts both halves; they are two faces of the solid, not pieces of one,
 * and stay two, each under its own name, so the chamfer moved back gives the solid it was.
 */
class HalvedHoleChamferTest {
    private fun body(): Body {
        val block = box(40.0, 30.0, 20.0)
        val chamfered = Blends.chamfer(block, Blends.edgesBetween(block, FaceName("box.top"), FaceName("box.side0")), 3.0, "c").orThrow()
        val bored = Booleans.subtract(chamfered, cylinder(1.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 1.5, -10.0)), "hole")).orThrow()
        return halvedWall(bored, FaceName("hole.side0"), ownNames = true)
    }

    @Test
    fun aChamferThroughAHalvedHoleMovesOutAndInAndBack() {
        val body = body()
        val chamfer = body.faces.single { it.name.value.startsWith("c[") }.name
        assertNotNull(ChamferMoves.chamferOf(body, chamfer), "the chamfer is one")
        listOf(0.5, -0.5, 0.05).forEach { by -> assertMovesBack(body, chamfer, by, Shells.moveFace(body, chamfer, by).orThrow()) }
    }
}
