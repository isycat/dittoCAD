package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweptVolumes
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A flat face moved along its normal by the volume it sweeps, each move compared with the same solid built by Booleans
 * from scratch: the face's walls run on as they lie, and whatever else of the body the volume reaches is met as it stands.
 */
class SweptVolumesTest {
    private fun moved(body: Body, face: String, distance: Double) = SweptVolumes.moved(body, FaceName(face), distance, Tolerance.DEFAULT)

    private fun volume(body: Body) = checkedProperties(body).volume

    private fun plate() = box(SIZE, SIZE, THICK, name = "plate")

    @Test
    fun aTopPushedInAndPulledOutMovesAsTheBlockMadeThatThick() {
        assertNear(SIZE * SIZE * (THICK - PUSH), volume(moved(plate(), "plate.top", -PUSH)), 1e-9, "pushed in:")
        assertNear(SIZE * SIZE * (THICK + PUSH), volume(moved(plate(), "plate.top", PUSH)), 1e-9, "pulled out:")
    }

    @Test
    fun aTopPushedPastACounterboresFloorLeavesTheFloorStanding() {
        val bored = Booleans.subtract(plate(), cylinder(BORE, THICK, centre(0.0), "bore")).orThrow()
        val counterbored = Booleans.subtract(bored, cylinder(COUNTERBORE, SINK, centre(THICK - SINK), "sink")).orThrow()
        val pushed = moved(counterbored, "plate.top", -(SINK + PUSH))
        val round = SIZE * SIZE - PI * COUNTERBORE * COUNTERBORE
        val floor = PI * (COUNTERBORE * COUNTERBORE - BORE * BORE)
        assertNear(round * (THICK - SINK - PUSH) + floor * (THICK - SINK), volume(pushed), 1e-9, "the counterbore pushed past:")
        assertEquals(1, pushed.facesCalled(FaceName("plate.top")).size, "the top is one face")
    }

    @Test
    fun aPinOnAFaceRunsOnWithItEitherWay() {
        val pinned = Booleans.union(plate(), cylinder(PIN, PIN_HIGH, centre(THICK), "pin")).orThrow()
        val pin = PI * PIN * PIN
        assertNear(SIZE * SIZE * (THICK - PUSH) + pin * (PIN_HIGH + PUSH), volume(moved(pinned, "plate.top", -PUSH)), 1e-9, "pushed in:")
        assertNear(SIZE * SIZE * (THICK + PUSH) + pin * (PIN_HIGH - PUSH), volume(moved(pinned, "plate.top", PUSH)), 1e-9, "pulled out:")
        val past = PIN_HIGH + PUSH
        val sunk = SIZE * SIZE * (THICK + past) - pin * PUSH
        assertNear(sunk, volume(moved(pinned, "plate.top", past)), 1e-9, "pulled out past its top, left sunk:")
    }

    @Test
    fun aTopRunningSmoothlyIntoAWallStepsStraightFromIt() {
        val ledge = cylinder(LEDGE, SIZE, Frame(Vec3(0.0, SIZE, THICK - LEDGE), Vec3.Y, Vec3.Z), "ledge")
        val bulged = Booleans.union(plate(), ledge).orThrow()
        val half = PI * LEDGE * LEDGE / 2 * SIZE
        assertNear(SIZE * SIZE * (THICK - PUSH) + half, volume(moved(bulged, "plate.top", -PUSH)), 1e-9, "pushed in:")
        assertNear(SIZE * SIZE * (THICK + PUSH) + half, volume(moved(bulged, "plate.top", PUSH)), 1e-9, "pulled out:")
    }

    @Test
    fun aBoredBossOnAFacePulledOutKeepsItsBore() {
        val boss = Booleans.union(plate(), cylinder(PIN, PIN_HIGH, centre(THICK), "pin")).orThrow()
        val hole = PIN / 2
        val bored = Booleans.subtract(boss, cylinder(hole, THICK + PIN_HIGH, centre(0.0), "bore")).orThrow()
        val ring = PI * (PIN * PIN - hole * hole)
        val expected = SIZE * SIZE * (THICK + PUSH) + ring * (PIN_HIGH - PUSH) - PI * hole * hole * (THICK + PUSH)
        assertNear(expected, volume(moved(bored, "plate.top", PUSH)), 1e-9, "the bore stays open:")
    }

    @Test
    fun aBoreUnderAFacePulledOutRunsOnWithIt() {
        val blind = Booleans.subtract(plate(), cylinder(BORE, SINK, centre(THICK - SINK), "bore")).orThrow()
        val pulled = moved(blind, "plate.top", PUSH)
        assertNear(SIZE * SIZE * (THICK + PUSH) - PI * BORE * BORE * (SINK + PUSH), volume(pulled), 1e-9, "the bore runs on:")
    }

    @Test
    fun aStepsFloorPulledPastTheTopItWasCutFromStandsAboveIt() {
        val step = Booleans.subtract(plate(), box(SIZE / 2, SIZE, SINK, at = Vec3(SIZE / 2, 0.0, THICK - SINK), name = "step")).orThrow()
        val pulled = moved(step, "step.bottom", SINK + PUSH)
        assertNear(SIZE * SIZE / 2 * THICK + SIZE * SIZE / 2 * (THICK + PUSH), volume(pulled), 1e-9, "the floor stands above:")
    }

    @Test
    fun aTopPushedIntoACrossHoleOpensIt() {
        val hole = cylinder(BORE, SIZE, Frame(Vec3(0.0, SIZE / 2, THICK / 2), Vec3.Y, Vec3.Z), "cross")
        val crossed = Booleans.subtract(plate(), hole).orThrow()
        val depth = THICK / 2 + PUSH
        val pushed = moved(crossed, "plate.top", -depth)
        val built = Booleans.subtract(box(SIZE, SIZE, THICK - depth, name = "plate"), hole).orThrow()
        assertNear(volume(built), volume(pushed), 1e-9, "the hole opened into a groove:")
    }

    @Test
    fun aTopPushedPastAGrooveAlongItsEdgeTakesTheLayerItPasses() {
        val groove = cylinder(BORE, SIZE, Frame(Vec3(SIZE, 0.0, THICK), Vec3.X, -Vec3.Z), "groove")
        val grooved = Booleans.subtract(plate(), groove).orThrow()
        val depth = BORE + PUSH
        val pushed = moved(grooved, "plate.top", -depth)
        assertNear(SIZE * SIZE * (THICK - depth), volume(pushed), 1e-9, "past the groove's floor:")
        assertEquals(1, pushed.facesCalled(FaceName("plate.top")).size, "the top is one face")
    }

    @Test
    fun aGroovesFlankPulledAcrossItClosesUpAndFillsIt() {
        val grooved = grooved(0.0)
        val flank = grooved.faces.single { it.name.value.startsWith("vee.side") && it.bounds.center.x > SIZE / 2 }
        // The flank closes up where it reaches the far flank's top edge, the groove's width at the top over root two.
        val pulled = moved(grooved, flank.name.value, GROOVE * 2 / kotlin.math.sqrt(2.0) + PUSH)
        assertNear(SIZE * SIZE * THICK, volume(pulled), 1e-9, "the groove filled:")
        assertEquals(emptyList(), pulled.facesCalled(flank.name), "none of the flank is left")
    }

    @Test
    fun aGroovesFloorPushedInPastWhereItsFlanksMeetLeavesThemMeetingSharp() {
        val floored = grooved(GROOVE / 2)
        val floor = floored.faces.single { it.name.value.startsWith("vee.side") && it.bounds.size.z < PUSH }
        val pushed = moved(floored, floor.name.value, -(GROOVE / 2 + PUSH))
        assertNear(volume(grooved(0.0)), volume(pushed), 1e-9, "the groove cut sharp to its root:")
        assertEquals(emptyList(), pushed.facesCalled(floor.name), "none of the floor is left")
    }

    /** The plate with a groove along it, its flanks closing to a root below the top, cut flat [floor] above the root. */
    private fun grooved(floor: Double): Body {
        val root = Vec2(SIZE / 2, THICK - GROOVE)
        val tops = listOf(Vec2(SIZE / 2 + GROOVE, THICK + GROOVE), Vec2(SIZE / 2 - GROOVE, THICK + GROOVE))
        val flat = floor / (THICK + GROOVE - root.y)
        val bottom = if (floor == 0.0) listOf(root) else tops.reversed().map { root + (it - root) * flat }
        val cutter = Solids.extrude(Profile.polygon(bottom + tops), Frame(Vec3(0.0, SIZE, 0.0), Vec3.X, Vec3.Z), SIZE, "vee").orThrow()
        return Booleans.subtract(plate(), cutter).orThrow()
    }

    @Test
    fun aDraftedPocketsFloorRaisedMovesAsThePocketCutShallower() {
        assertNear(volume(pocket(DEEP - PUSH)), volume(moved(pocket(DEEP), "pocket.side0", PUSH)), 1e-9, "raised:")
        assertNear(volume(pocket(DEEP + PUSH)), volume(moved(pocket(DEEP), "pocket.side0", -PUSH)), 1e-9, "lowered:")
    }

    @Test
    fun aTopPulledPastWhereACornersEdgeClosesUpGoesOnBetweenTheWallsLeft() {
        val before = drafted(THICK)
        assertEquals(5, before.faceCalled(FaceName("block.top"))?.edges?.size, "the corner's flat meets the top")
        val pulled = moved(before, "block.top", PAST_CLOSE)
        assertEquals(4, pulled.faceCalled(FaceName("block.top"))?.edges?.size, "the corner's flat ends below the top")
        assertNear(volume(drafted(THICK + PAST_CLOSE)), volume(pulled), 1e-9, "past the corner's edge:")
        assertEquals(1, pulled.facesCalled(FaceName("block.top")).size, "the top is one face")
    }

    /**
     * A block [high], two of its sides drafted in as they rise and the upright corner between them cut off by a flat
     * just wider than the drafts take in by the block's own height: the top's edge along that flat closes up a little
     * above it.
     */
    private fun drafted(high: Double): Body {
        val block = box(SIZE, SIZE, high, name = "block")
        val lean = Vec3(kotlin.math.cos(DRAFT_ANGLE), 0.0, kotlin.math.sin(DRAFT_ANGLE))
        val xSide = cutter(Vec3(SIZE, 0.0, 0.0), lean, Vec3.Y, "x")
        val ySide = cutter(Vec3(0.0, SIZE, 0.0), Vec3(0.0, lean.x, lean.z), -Vec3.X, "y")
        val corner =
            cutter(Vec3(SIZE - CORNER_CUT, SIZE, 0.0), Vec3(1.0, 1.0, 0.0).normalized(), Vec3(-1.0, 1.0, 0.0).normalized(), "corner")
        return listOf(xSide, ySide, corner).fold(block) { cut, tool -> Booleans.subtract(cut, tool).orThrow() }
    }

    /** A block that takes away all past the plane through [at] facing [out], [along] a line in that plane. */
    private fun cutter(at: Vec3, out: Vec3, along: Vec3, name: String): Body {
        val up = out cross along
        return Solids.box(Vec3(SIZE, 4 * SIZE, 4 * SIZE), name, Frame(at - along * (2 * SIZE) - up * SIZE, out, along)).orThrow()
    }

    /** The plate with a pocket cut [deep] into its top, one wall drafted, leaning back as it rises from where the floor met it at [DEEP]. */
    private fun pocket(deep: Double): Body {
        val floor = THICK - deep
        val lean = { z: Double -> WALL - (z - (THICK - DEEP)) * tan(DRAFT) }
        val side = Profile.polygon(
            listOf(Vec2(lean(floor), floor), Vec2(WALL + POCKET, floor), Vec2(WALL + POCKET, 2 * THICK), Vec2(lean(2 * THICK), 2 * THICK)),
        )
        val cutter = Solids.extrude(side, Frame(Vec3(WALL, 0.0, 0.0), Vec3.Y, Vec3.Z), POCKET, "pocket").orThrow()
        return Booleans.subtract(plate(), cutter).orThrow()
    }

    private fun centre(z: Double) = Frame(Vec3(SIZE / 2, SIZE / 2, z), Vec3.X, Vec3.Y)

    private companion object {
        const val SIZE = 40.0
        const val THICK = 10.0
        const val PUSH = 0.5
        const val BORE = 3.0
        const val COUNTERBORE = 6.0
        const val SINK = 3.0
        const val PIN = 3.0
        const val PIN_HIGH = 5.0
        const val LEDGE = 2.0
        const val WALL = 5.0
        const val POCKET = 20.0
        const val DEEP = 6.0
        const val DRAFT = 0.12
        const val DRAFT_ANGLE = 0.05
        const val CORNER_CUT = 1.04
        const val PAST_CLOSE = 0.6
        const val GROOVE = 2.0
    }
}
