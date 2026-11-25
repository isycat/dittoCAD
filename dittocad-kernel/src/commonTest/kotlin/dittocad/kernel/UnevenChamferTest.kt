package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chamfer takes two distances: one back along the face named as its first, the other back along the face on the
 * other side of the edge. The cuts are checked against the cone formulas, on a post's rim and on a blind hole's floor.
 */
class UnevenChamferTest {
    private val post = Solids.cylinder(RADIUS, HEIGHT, "p").orThrow()
    private val rim = Blends.edgesBetween(post, FaceName("p.top"), FaceName("p.side0"))

    @Test
    fun aPostRimChamferedFiveAlongTheTopAndThreeDownTheWallIsAConeThreeHigh() {
        val made = Blends.chamfer(post, rim, 5.0, "c", second = 3.0, along = setOf(FaceName("p.top"))).orThrow()
        assertNear(PI * RADIUS * RADIUS * HEIGHT - 50 * PI, checkedProperties(made).volume)
        assertEquals(1, made.faces.count { it.surface is Cone }, "the chamfer's cone")
        assertEquals(null, made.faceNamed(FaceName("p.top")), "the top is gone: the chamfer reaches the axis")
    }

    @Test
    fun theFirstDistanceRunsAlongTheFaceNamedNotTheOneThatWasPickedFirst() {
        val onTop = Blends.chamfer(post, rim, 3.0, "c", second = 5.0, along = setOf(FaceName("p.top"))).orThrow()
        val onWall = Blends.chamfer(post, rim, 5.0, "c", second = 3.0, along = setOf(FaceName("p.side0"))).orThrow()
        assertNear(PI * RADIUS * RADIUS * HEIGHT - 60 * PI, checkedProperties(onTop).volume, what = "3 along the top, 5 down the wall")
        assertNear(checkedProperties(onTop).volume, checkedProperties(onWall).volume, what = "5 down the wall, 3 along the top")
    }

    @Test
    fun anEdgeBetweenNoFaceNamedTakesTheFirstDistanceAlongTheFaceWhoseNameSortsFirst() {
        val unnamed = Blends.chamfer(post, rim, 5.0, "c", second = 3.0, along = setOf(FaceName("elsewhere"))).orThrow()
        val sorted = Blends.chamfer(post, rim, 5.0, "c", second = 3.0, along = setOf(FaceName("p.side0"))).orThrow()
        assertNear(checkedProperties(sorted).volume, checkedProperties(unnamed).volume, what = "p.side0 sorts before p.top")
    }

    @Test
    fun withNoSecondDistanceBothAreTheFirst() {
        val even = Blends.chamfer(post, rim, 2.0, "c").orThrow()
        val same = Blends.chamfer(post, rim, 2.0, "c", second = 2.0, along = setOf(FaceName("p.top"))).orThrow()
        assertNear(checkedProperties(even).volume, checkedProperties(same).volume)
        assertNear(PI * RADIUS * RADIUS * HEIGHT - PI * 2.0 * 2.0 * (RADIUS - 2.0 / 3), checkedProperties(even).volume, relative = 1e-6)
    }

    @Test
    fun aBlindHolesFloorChamferedToAnInclusiveAngleOf118DegreesIsACone() {
        val block = Solids.box(Vec3(30.0, 30.0, 20.0), "b").orThrow()
        val tool = Solids.cylinder(HOLE, 12.0, "hole", Frame(Vec3(15.0, 15.0, 10.0), Vec3.X, Vec3.Y)).orThrow()
        val drilled = Booleans.subtract(block, tool).orThrow()
        val floor = Blends.edgesBetween(drilled, FaceName("hole.bottom"), FaceName("hole.side0"))
        listOf(90.0, 118.0, 135.0).forEach { point ->
            val rise = HOLE / tan(point / 2 * PI / 180)
            val made = Blends.chamfer(drilled, floor, HOLE, "c", second = rise, along = setOf(FaceName("hole.bottom"))).orThrow()
            val added = 2.0 / 3 * PI * HOLE * HOLE * rise
            assertNear(
                checkedProperties(drilled).volume + added,
                checkedProperties(made).volume,
                relative = 1e-7,
                what = "a $point degree point",
            )
        }
    }

    @Test
    fun aStraightEdgeTakesHalfTheProductOfItsTwoDistancesForEachLengthOfEdge() {
        val block = Solids.box(Vec3(20.0, 20.0, 10.0), "b").orThrow()
        val edge = Blends.edgesBetween(block, FaceName("b.top"), FaceName("b.side0"))
        val made = Blends.chamfer(block, edge, 3.0, "c", second = 2.0, along = setOf(FaceName("b.top"))).orThrow()
        assertNear(4000.0 - 3.0 * 2.0 / 2 * 20.0, checkedProperties(made).volume)
    }

    private companion object {
        const val RADIUS = 5.0
        const val HEIGHT = 10.0
        const val HOLE = 4.0
    }
}
