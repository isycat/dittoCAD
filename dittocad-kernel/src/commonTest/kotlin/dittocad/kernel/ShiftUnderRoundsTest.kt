package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.tan
import kotlin.test.Test

/**
 * A pocket's floor dragged up, the round between it and a wall running into the round of the pocket's upright corner,
 * where the other wall is drafted, tangent to it where they meet. The floor's round comes off, the floor goes up sharp,
 * and the round goes back along its edge, as the pocket cut that much shallower has it.
 */
class ShiftUnderRoundsTest {
    /**
     * The block with a pocket cut [deep] into its top, one of its walls drafted, leaning back as it rises from where the
     * floor met it at [DEEP]; the upright corner between the drafted wall and an end wall rounded, then the edge between
     * the floor and that end wall.
     */
    private fun block(deep: Double): Body {
        val box = Solids.box(Vec3(WIDTH, DEPTH, HEIGHT), "block").orThrow()
        val floor = HEIGHT - deep
        val lean = { z: Double -> WALL - (z - (HEIGHT - DEEP)) * tan(DRAFT) }
        val side = Profile.polygon(
            listOf(
                Vec2(lean(floor), floor),
                Vec2(WALL + POCKET, floor),
                Vec2(WALL + POCKET, 2 * HEIGHT),
                Vec2(lean(2 * HEIGHT), 2 * HEIGHT),
            ),
        )
        val cutter = Solids.extrude(side, Frame(Vec3(WALL, 0.0, 0.0), Vec3.Y, Vec3.Z), POCKET, "pocket").orThrow()
        val pocket = Booleans.subtract(box, cutter).orThrow()
        val upright = Blends.edgesBetween(pocket, FaceName("pocket.side3"), FaceName("pocket.top"))
        val cornered = Blends.fillet(pocket, upright, CORNER, "corner").orThrow()
        val rim = Blends.edgesBetween(cornered, FaceName("pocket.side0"), FaceName("pocket.top"))
        return Blends.fillet(cornered, rim, RIM, "rim").orThrow()
    }

    @Test
    fun aPocketsFloorGoesUpUnderItsRound() {
        val raised = Shells.shiftFace(block(DEEP), FaceName("pocket.side0"), Vec3.Z * PULL).orThrow()
        assertNear(checkedProperties(block(DEEP - PULL)).volume, checkedProperties(raised).volume, 1e-6, "the pocket's floor raised:")
    }

    private companion object {
        const val WIDTH = 40.0
        const val DEPTH = 30.0
        const val HEIGHT = 20.0
        const val POCKET = 20.0
        const val WALL = 5.0
        const val DEEP = 8.0
        const val DRAFT = 0.12
        const val CORNER = 2.0
        const val RIM = 1.0
        const val PULL = 0.5
    }
}
