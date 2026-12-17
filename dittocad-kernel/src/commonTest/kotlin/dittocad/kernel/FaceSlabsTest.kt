package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Shells whose walls are built as the slabs under the faces that stay, the fills between them inside the body's
 * corners and the slabs run on past an opening: the body less a hollow that keeps the wall's thickness from every face
 * that stays, its corners sharp where the faces' offsets meet.
 */
class FaceSlabsTest {
    /** A prism of [corners], drawn across Y and run 10 along it. */
    private fun prism(vararg corners: Vec2): Body = Solids.extrude(
        Profile(ProfileLoop.Path(corners.first(), corners.drop(1).map { Segment.LineTo(it) } + Segment.LineTo(corners.first()))),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        LENGTH,
        "p",
    ).orThrow()

    /**
     * A block 10 square across, a rib 0.6 wide and 0.2 high along its top, opened at its foot and shelled 0.5. The
     * rib is narrower than two walls: the offsets of its sides cross before its top's does, so it has no hollow of its
     * own and the fills inside its foot's corners close the top wall over it. The hollow is a box 9 across, 9 along
     * and 9.5 up from the opened foot.
     */
    @Test
    fun aRibNarrowerThanTwoWallsLeavesTheTopWallWhole() {
        val body = prism(
            Vec2(0.0, 0.0),
            Vec2(SIDE, 0.0),
            Vec2(SIDE, SIDE),
            Vec2(RIB_FROM + RIB, SIDE),
            Vec2(RIB_FROM + RIB, SIDE + RISE),
            Vec2(RIB_FROM, SIDE + RISE),
            Vec2(RIB_FROM, SIDE),
            Vec2(0.0, SIDE),
        )
        val foot = body.faces.single { it.bounds.maxZ < Tolerance.DEFAULT.linear }
        val walls = FaceSlabs(WALL, Tolerance.DEFAULT).hollow(body, setOf(foot.name))
        val hollow = (SIDE - 2 * WALL) * (LENGTH - 2 * WALL) * (SIDE - WALL)
        assertNear(SIDE * SIDE * LENGTH + RIB * RISE * LENGTH - hollow, checkedProperties(walls).volume, what = "the ribbed block's walls")
    }

    /**
     * A block 10 wide whose top slopes from 10 high at one side to 8 at the other, opened at its top and shelled 0.5.
     * The low side's wall runs on past its top edge to the sloping top, where the hollow opens: the hollow is 9 along,
     * between the side walls' faces 0.5 and 9.5 across, from the foot's wall 0.5 up to the slope.
     */
    @Test
    fun aWallBesideASlopingOpeningRunsOnToTheSlope() {
        val body = prism(Vec2(0.0, 0.0), Vec2(SIDE, 0.0), Vec2(SIDE, SIDE - DROP), Vec2(0.0, SIDE))
        val top = body.faces.single { it.bounds.minZ > SIDE - DROP - Tolerance.DEFAULT.linear }
        val walls = FaceSlabs(WALL, Tolerance.DEFAULT).hollow(body, setOf(top.name))
        // Under a slope falling DROP over SIDE, from x = WALL to SIDE − WALL, above z = WALL.
        val slope = DROP / SIDE
        val (from, to) = WALL to SIDE - WALL
        val across = (SIDE - WALL) * (to - from) - slope * (to * to - from * from) / 2
        assertNear(
            SIDE * (SIDE - DROP / 2) * LENGTH - across * (LENGTH - 2 * WALL),
            checkedProperties(walls).volume,
            what = "the sloped block's walls",
        )
    }

    /**
     * A block whose top is two flat faces a hair off level with each other, the turn between them 2e-9 radians, under
     * the tolerance's 1e-10 for a direction but its walls' sides along their edge 1e-9 apart, well within its 1e-7 for
     * a length: their slabs are one, as a flat top's are, and the walls take the same Boolean work.
     */
    @Test
    fun facesAHairOffSmoothHaveOneSlab() {
        fun walled(rise: Double): Pair<Double, Long> {
            val body = prism(Vec2(0.0, 0.0), Vec2(SIDE, 0.0), Vec2(SIDE, SIDE), Vec2(SIDE / 2, SIDE + rise), Vec2(0.0, SIDE))
            val foot = body.faces.single { it.bounds.maxZ < Tolerance.DEFAULT.linear }
            val before = BooleanWork.runs
            val walls = FaceSlabs(WALL, Tolerance.DEFAULT).hollow(body, setOf(foot.name))
            return checkedProperties(walls).volume to BooleanWork.runs - before
        }
        val (flat, flatWork) = walled(0.0)
        val (bent, bentWork) = walled(SIDE / 2 * HAIR)
        assertNear(flat, bent, relative = 1e-6, what = "the bent top's walls")
        assertEquals(flatWork, bentWork, "the bent top's slabs are joined as the flat top's")
    }

    private companion object {
        const val HAIR = 2e-9
        const val SIDE = 10.0
        const val LENGTH = 10.0
        const val WALL = 0.5
        const val RIB = 0.6
        const val RIB_FROM = 4.7
        const val RISE = 0.2
        const val DROP = 2.0
    }
}
