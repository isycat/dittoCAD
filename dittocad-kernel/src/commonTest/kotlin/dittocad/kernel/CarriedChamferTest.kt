package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test

/**
 * A wedge's upright edge rounded, the foot of the wall and its round chamfered along the floor: a flat chamfer along
 * the wall and a cone round the round. The wall moved carries its round along the other wall, and the chamfers with
 * them along the floor: they keep their width, and the body is the wedge made that much wider (the reference door-stop STEP fixture,
 * wall 63, its round 25 and the chamfers 41 and 32 at their foot, where met anew the chamfer grew by the move).
 */
class CarriedChamferTest {
    @Test
    fun theChamferAtAWallsFootGoesWithTheWallAndItsRound() {
        val made = block(WIDE)
        listOf(BY, -BY).forEach { by ->
            val moved = Shells.moveFace(made, FaceName("a.side1"), by).orThrow()
            assertNear(checkedProperties(block(WIDE + by)).volume, checkedProperties(moved).volume, 1e-9, "the wall moved $by:")
        }
    }

    /** A wedge [wide] by 20, its top falling 8 in 30, its upright edge at the low end rounded [BIG], its foot there chamfered [CHAMFER]. */
    private fun block(wide: Double): Body {
        val prism = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(wide, 0.0), Vec2(wide, HIGH - FALL * wide), Vec2(0.0, HIGH))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            DEEP,
            "a",
        ).orThrow()
        val upright = prism.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == wide && it.position.y == -DEEP }
        }
        val rounded = Blends.fillet(prism, listOf(upright), BIG, "big").orThrow()
        val floor = rounded.faces.single { it.name == FaceName("a.side0") }
        val round = rounded.faces.single { it.surface is Cylinder }
        val foot = floor.edges.filter { edge ->
            rounded.faces.any { it !== floor && edge in it.edges && (it === round || it.name == FaceName("a.side1")) }
        }
        return Blends.chamfer(rounded, foot, CHAMFER, "foot", chain = true).orThrow()
    }

    private companion object {
        const val WIDE = 30.0
        const val HIGH = 20.0
        const val FALL = 8.0 / 30.0
        const val DEEP = 20.0
        const val BIG = 6.0
        const val CHAMFER = 0.5
        const val BY = 2.0
    }
}
