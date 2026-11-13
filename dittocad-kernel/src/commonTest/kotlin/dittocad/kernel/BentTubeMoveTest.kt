package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val TUBE = 3.0
private const val BEND = 20.0
private const val STRAIGHT = 30.0
private const val BORE = 6.0
private const val RIM = 1.0

/**
 * A bent tube, as a file holds a wire bent to shape (the Wabeco assembly's feed lever's rod): straights and bends of one
 * tube, cylinders and tori that run on into each other round their sections, each in halves. Any piece of it made
 * thicker or thinner is the whole tube made so: its bends stay bends of it, and do not stand apart from the straights.
 */
class BentTubeMoveTest {
    /** Up [STRAIGHT], a quarter bend of radius [BEND], then [STRAIGHT] along +x, a tube [radius] round. */
    private fun tube(radius: Double): Body {
        val path = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, STRAIGHT)),
                PathPiece.ArcTo(Vec3(BEND, 0.0, STRAIGHT + BEND), Vec3(BEND, 0.0, STRAIGHT), Vec3.Y),
                PathPiece.LineTo(Vec3(BEND + STRAIGHT, 0.0, STRAIGHT + BEND)),
            ),
        )
        return Solids.sweep(Profile.circle(radius), Frame.WORLD, path, "s").orThrow()
    }

    private val length = 2 * STRAIGHT + BEND * PI / 2

    @Test
    fun anyPieceOfABentTubeMovedIsTheWholeTubeMadeThatThick() {
        val body = tube(TUBE)
        val pieces = body.faces.filter { it.surface is Cylinder || it.surface is Torus }
        assertEquals(6, pieces.size, "two straights and a bend, each in halves")
        pieces.forEach { piece ->
            listOf(0.5, -0.5).forEach { by ->
                val moved = Shells.moveFace(body, piece.name, by).orThrow()
                val radius = TUBE + by
                assertNear(PI * radius * radius * length, checkedProperties(moved).volume, what = "${piece.name.value} moved $by:")
                assertEquals(body.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
                assertMovesBack(body, piece.name, by, moved)
            }
        }
    }

    /** A plate drilled [bore] round, the hole's rim rounded [RIM]: a torus about the hole's own axis, no piece of a tube. */
    private fun rimmed(bore: Double): Body {
        val hole = cylinder(bore, 30.0, Frame.WORLD.copy(origin = Vec3(20.0, 15.0, -10.0)), "hole")
        val drilled = Booleans.subtract(box(40.0, 30.0, 10.0, name = "plate"), hole).orThrow()
        return Blends.fillet(drilled, Blends.edgesBetween(drilled, FaceName("plate.top"), FaceName("hole.side0")), RIM, "rim").orThrow()
    }

    /**
     * A hole's wall meets the round along its rim on a circle of the hole's radius about the torus's own axis: no section
     * of a tube, and the wall moves alone, as the round's own. (A circle about a torus's axis was asked which way round
     * the torus runs there, which no way is: the move stopped on a fault, the Wabeco base plate's holes among them.)
     */
    @Test
    fun aHolesRoundedRimIsNoPieceOfATube() {
        val body = rimmed(BORE)
        val wall = body.faces.single { it.name == FaceName("hole.side0") }
        val rim = body.faces.single { it.surface is Torus }
        val edge = wall.edges.single { it in rim.edges }
        assertFalse(FaceMoves.tube(edge, wall, rim, Tolerance.DEFAULT), "the rim's edge is no section of a tube")
        listOf(0.5, -0.5).forEach { by ->
            val moved = Shells.moveFace(body, wall.name, by).orThrow()
            assertNear(checkedProperties(rimmed(BORE - by)).volume, checkedProperties(moved).volume, what = "moved $by:")
            assertMovesBack(body, wall.name, by, moved)
        }
    }
}
