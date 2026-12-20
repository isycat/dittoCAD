package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The most bodies the range of a block's top builds and checks, and the most moves it begins, a quarter above what it takes. */
private const val BLOCK_BUILT = 5L
private const val BLOCK_BEGUN = 54L

/** How many more moves a block ten times the size may begin: three halvings and a little, for ten times as far to look. */
private const val LARGER_BEGUN = 8L

/** The same for a face that runs through its body before its faces stop meeting, sought among the points the body turns at: 13. */
private const val RUN_INTO_BUILT = 16L

private const val SLANT = 0.4

/** The same for a floor whose way meets a rim of radius [RIM] [JUST_PAST] the least move: 23 begun, halving from afar took 36. */
private const val NEAR_BUILT = 12L
private const val NEAR_BEGUN = 28L
private const val JUST_PAST = 0.0015
private const val RIM = 10.0

/** The same for a fillet of radius [FILLET] along a block's top edge: halving down from a kilometre each way took 50. */
private const val ROUND_BUILT = 44L
private const val FILLET = 2.0

/** How much further in all than its range a hole's trial moves go, at most: a quarter above what they take. */
private const val TRAVELLED = 20.0

/** The most times a range takes the fillets beside its face off or fills the holes beside it: once each way of getting there. */
private const val READIED = 2L

/**
 * A face's range is found with a handful of bodies built (regression case 378: the range of a face of a file's solid took
 * minutes, each of about a hundred trial moves a body built and checked whole), and is dropped once it is wanted no
 * more. The work is counted, whatever else the machine does.
 */
class MoveRangeWorkTest {
    private fun top(body: Body): FaceName = body.faces.first { it.normalAt(it.edges.first().midpoint).z > 0.99 }.name

    /** What [work] gives, with how many bodies it built and how many moves it began. */
    private fun <T> counted(work: () -> T): Triple<T, Long, Long> {
        val (built, begun) = MoveWork.built to MoveWork.begun
        return work().let { Triple(it, MoveWork.built - built, MoveWork.begun - begun) }
    }

    @Test
    fun theRangeOfABlocksTopBuildsAHandfulOfBodies() {
        val block = box(30.0, 20.0, 10.0)
        val (range, built, begun) = counted { Shells.moveRange(block, top(block)) }
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "up without end")
        assertTrue(range.start in -10.0..-10.0 + 1e-3, "down to its height: $range")
        assertTrue(built <= BLOCK_BUILT, "the range built $built bodies")
        assertTrue(begun <= BLOCK_BEGUN, "the range began $begun moves")
    }

    /** A block ten times the size asks no more: the work goes with how the faces meet, not with how far the face goes. */
    @Test
    fun aLargerBlockAsksNoMoreBodies() {
        val block = box(300.0, 200.0, 100.0)
        val (range, built, begun) = counted { Shells.moveRange(block, top(block)) }
        assertTrue(range.start in -100.0..-100.0 + 1e-3, "down to its height: $range")
        assertTrue(built <= BLOCK_BUILT, "the range built $built bodies")
        assertTrue(begun <= BLOCK_BEGUN + LARGER_BEGUN, "the range began $begun moves")
    }

    /**
     * A floor raised past the low side of a slanted rim above it goes on, cut there, to the rim's high side, where
     * nothing is left: where it stops is sought among the points the body turns at, in a dozen bodies.
     */
    @Test
    fun aFaceThatRunsThroughItsBodyIsFoundAmongThePointsTheBodyTurnsAt() {
        val slant = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
            .transformed(Transform.translation(Vec3(0.0, 0.0, 15.0)) after Transform.rotation(Vec3.X, SLANT))
        val slanted = Booleans.subtract(cylinder(10.0, 20.0), slant).orThrow()
        val (range, built, _) = counted { Shells.moveRange(slanted, FaceName("cylinder.bottom")) }
        val high = 15.0 + 10.0 * tan(SLANT)
        assertTrue(abs(range.start + high) <= 2e-3, "up as far as the rim's high side at $high: $range")
        assertTrue(built <= RUN_INTO_BUILT, "the range built $built bodies")
    }

    /**
     * A floor whose way runs past the low side of a slanted rim just past the least move is found going on to the
     * rim's high side in a few moves, not by halving down from as far as its faces meet (regression case 402: a chamfer of
     * Wabeco's base that went 1.6 µm was halved down to from 1.7 m, each move out there taking seconds).
     */
    @Test
    fun aFaceStoppedJustPastTheLeastMoveIsFoundNearby() {
        val slant = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
            .transformed(Transform.translation(Vec3(0.0, 0.0, RIM * tan(SLANT) + JUST_PAST)) after Transform.rotation(Vec3.X, SLANT))
        val slanted = Booleans.subtract(cylinder(RIM, 20.0), slant).orThrow()
        val (range, built, begun) = counted { Shells.moveRange(slanted, FaceName("cylinder.bottom")) }
        assertTrue(abs(range.start + 2.0 * RIM * tan(SLANT) + JUST_PAST) <= 1e-3, "up as far as the rim's high side: $range")
        assertTrue(built <= NEAR_BUILT, "the range built $built bodies")
        assertTrue(begun <= NEAR_BEGUN, "the range began $begun moves")
    }

    /**
     * A fillet's range, which no meeting of the faces round it bounds, is sought out from where it stands, not halved
     * down to from a kilometre each way (the corner round of a box's base took a minute and sixty bodies).
     */
    @Test
    fun aFilletsRangeIsSoughtOutFromWhereItStands() {
        val block = box(30.0, 20.0, 10.0)
        val edge = block.edges.first { it.curve is Line && it.midpoint.z == 10.0 && it.midpoint.y == 0.0 }
        val rounded = Blends.fillet(block, listOf(edge), FILLET, "round").orThrow()
        val round = rounded.faces.first { it.name.value.startsWith("round") }.name
        val (range, built, _) = counted { Shells.moveRange(rounded, round) }
        assertTrue(range.start.isFinite() && range.endInclusive.isFinite(), "bounded both ways: $range")
        assertTrue(built <= ROUND_BUILT, "the range built $built bodies")
    }

    /**
     * A face with points its body turns at ahead of it is not asked first whether it goes a kilometre: a move refused far
     * off costs as much as the way is long (regression case 469: a corner round of a case's wall pushed in took 32 s to be
     * refused at a kilometre, 21 s more at half of that, 60 ms at 100 mm, and its range 71 s). A hole's range is sought
     * out from where its wall stands, the moves tried going no further in all than [TRAVELLED] times as far as it goes:
     * they went 50,000 times as far, a kilometre and more.
     */
    @Test
    fun aHoleIsNotWidenedAKilometreFirst() {
        val bit = cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, -10.0)), "hole")
        val drilled = Booleans.subtract(box(60.0, 40.0, 10.0, name = "plate"), bit).orThrow()
        val travelled = MoveWork.travelled
        val range = Shells.moveRange(drilled, FaceName("hole.side0"))
        val gone = MoveWork.travelled - travelled
        assertTrue(
            abs(range.start + 14.0) <= 1e-3 && abs(range.endInclusive - 6.0) <= 1e-3,
            "wider to the plate's side, narrower to nothing: $range",
        )
        assertTrue(gone <= TRAVELLED * (range.endInclusive - range.start), "the moves tried went $gone mm for a range of $range")
    }

    /**
     * A hole's wall under the fillet round its rim: each trial move takes the fillet off, moves the wall and puts the
     * fillet back. Taking it off is the same whatever the distance, and is done once for the whole range, not once a
     * move (a picked face of a file's cup spent seconds and gigabytes on it for each move tried).
     */
    @Test
    fun whatAMoveMakesReadyWhateverItsDistanceIsMadeOnceForARange() {
        val bit = cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, -10.0)), "hole")
        val drilled = Booleans.subtract(box(60.0, 40.0, 10.0, name = "plate"), bit).orThrow()
        val hole = FaceName("hole.side0")
        val rimmed = Blends.fillet(drilled, Blends.edgesBetween(drilled, hole, FaceName("plate.top")), 2.0, "rim").orThrow()
        val readied = MoveWork.readied
        val (range, _, begun) = counted { Shells.moveRange(rimmed, hole) }
        assertTrue(range.start < -1.0 && range.endInclusive > 1.0, "the hole goes wider and narrower: $range")
        assertTrue(begun > READIED, "the range began $begun moves")
        assertTrue(MoveWork.readied - readied <= READIED, "the fillet was taken off ${MoveWork.readied - readied} times")
    }

    @Test
    fun aRangeNoLongerWantedIsDroppedBeforeABodyIsBuilt() {
        val block = box(30.0, 20.0, 10.0)
        val (range, built, begun) = counted { Shells.moveRangeWhile(block, top(block)) { false } }
        assertNull(range, "dropped")
        assertEquals(0L to 0L, built to begun, "nothing built or begun")
    }

    @Test
    fun aRangeIsDroppedOnItsWay() {
        val block = box(30.0, 20.0, 10.0)
        val whole = counted { assertNotNull(Shells.moveRangeWhile(block, top(block)) { true }) }.third
        val asked = generateSequence(1) { it + 1 }.iterator()
        val (range, _, begun) = counted { Shells.moveRangeWhile(block, top(block)) { asked.next() <= 3 } }
        assertNull(range, "dropped")
        assertTrue(begun < whole && begun <= 3, "dropped after $begun of $whole moves begun")
    }

    @Test
    fun aMoveNoLongerWantedIsDropped() {
        val block = box(30.0, 20.0, 10.0)
        assertNull(Shells.moveFaceWhile(block, top(block), 5.0) { false }, "dropped")
        val moved = assertNotNull(Shells.moveFaceWhile(block, top(block), 5.0) { true }, "wanted").orThrow()
        assertNear(30.0 * 20.0 * 15.0, checkedProperties(moved).volume, what = "taller by 5")
    }

    /** How far a face's faces can be made to meet is known with no body built: what a handle shows at once. */
    @Test
    fun aHorizonBuildsNoBody() {
        val block = box(30.0, 20.0, 10.0)
        val (horizon, built, _) = counted { assertNotNull(Shells.moveHorizon(block, top(block))) }
        assertEquals(Double.POSITIVE_INFINITY, horizon.endInclusive, "up without end")
        assertTrue(horizon.start in -10.0..-10.0 + 1e-3, "down to its height: $horizon")
        assertEquals(0L, built, "no body built")
    }
}
