package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LONG = 60.0
private const val WIDE = 40.0
private const val THICK = 10.0
private const val BORE = 6.0
private const val SHAFT = 8.0
private const val TALL = 25.0
private const val CUT = 19.0

/**
 * A hole's wall and a shaft's side as a file writes them, in two halves that meet along two straight seams (the
 * Wabeco assembly: 794 of 860 radius changes of its holes, shafts and bosses were refused, one half moved alone standing
 * apart from the other). Either half moved is the whole wall moved: the hole or the shaft of the radius that gives.
 */
class HalvedCylinderTest {
    private val hole = FaceName("hole.side0")

    private fun drilled(radius: Double): Body = Booleans.subtract(
        box(LONG, WIDE, THICK, name = "plate"),
        cylinder(radius, 3 * THICK, Frame.WORLD.copy(origin = Vec3(LONG / 2, WIDE / 2, -THICK)), "hole"),
    ).orThrow()

    @Test
    fun aHolesWallInTwoHalvesIsWidenedAndNarrowedByEitherHalf() {
        val body = halvedWall(drilled(BORE), hole)
        listOf("a", "b").forEach { tag ->
            // A hole's wall faces its axis: moved in, back into the plate, the hole widens.
            listOf(-0.5, 0.5, -0.05).forEach { by ->
                val moved = Shells.moveFace(body, FaceName("${hole.value}.$tag"), by).orThrow()
                assertMovesBack(body, FaceName("${hole.value}.$tag"), by, moved)
                assertNear(checkedProperties(drilled(BORE - by)).volume, checkedProperties(moved).volume, 1e-9, "half $tag moved $by:")
                assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
            }
        }
    }

    @Test
    fun aShaftsSideInTwoHalvesIsMadeThickerAndThinnerByEitherHalf() {
        val body = halvedWall(cylinder(SHAFT, TALL, name = "shaft"), FaceName("shaft.side0"))
        listOf("a", "b").forEach { tag ->
            listOf(0.5, -0.5).forEach { by ->
                val moved = Shells.moveFace(body, FaceName("shaft.side0.$tag"), by).orThrow()
                assertMovesBack(body, FaceName("shaft.side0.$tag"), by, moved)
                assertNear(PI * (SHAFT + by) * (SHAFT + by) * TALL, checkedProperties(moved).volume, 1e-9, "half $tag moved $by:")
            }
        }
    }

    /**
     * A shaft cut off by a plane slanted across its axis at [CUT] above its foot, its side then halved with the seams
     * away from the plane's tilt, each half on a cylinder of its own: a screw's shank as a file writes it. Either half
     * moved is the shank of the radius that gives, the plane taking as much off it on one side as it leaves on the other.
     */
    @Test
    fun aSlantCutShaftInTwoHalvesIsMadeThickerAndThinnerByEitherHalf() {
        val slant = Transform.translation(Vec3(0.0, 0.0, CUT)) after Transform.rotation(Vec3.X, PI / 6)
        val tool = box(4 * TALL, 4 * TALL, TALL, Vec3(-2 * TALL, -2 * TALL, 0.0), "cut").transformed(slant)
        val body =
            halvedWall(Booleans.subtract(cylinder(SHAFT, TALL, name = "shaft"), tool).orThrow(), FaceName("shaft.side0"), apart = true)
        listOf("a", "b").forEach { tag ->
            listOf(0.05, -0.05, 0.5, -0.5).forEach { by ->
                val moved = Shells.moveFace(body, FaceName("shaft.side0.$tag"), by).orThrow()
                assertNear(PI * (SHAFT + by) * (SHAFT + by) * CUT, checkedProperties(moved).volume, 1e-9, "half $tag moved $by:")
            }
        }
    }

    @Test
    fun aHoleInTwoHalvesIsCarriedAcrossItsPlateByEitherHalf() {
        val body = halvedWall(drilled(BORE), hole)
        val moved = Shells.shiftFace(body, FaceName("${hole.value}.a"), Vec3(8.0, -5.0, 0.0)).orThrow()
        assertNear(checkedProperties(body).volume, checkedProperties(moved).volume, 1e-9, "as much plate as before:")
        moved.faces.filter { it.surface is Cylinder }.forEach { half ->
            assertNear(
                Vec3(LONG / 2 + 8.0, WIDE / 2 - 5.0, 0.0),
                (half.surface as Cylinder).frame.origin.copy(z = 0.0),
                what = "${half.name.value} went with it:",
            )
        }
    }
}
