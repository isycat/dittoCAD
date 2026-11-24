package dittocad.kernel

import dittocad.kernel.boolean.runOnFurtherPast
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.readyToMove
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A face's moves made ready before a drag asks them ([readyToMove]): its first step, made ready while the
 * pointer is on its handle, and the step past where the walls beside it run on further, made ready as the drag comes
 * near, make nothing ready themselves, and come to the very body a move made alone does. A bottle's B-spline band, the
 * walls beside it run on, stands for a large imported part's face (a Voron toolhead's: 1.9 s a step there, 1.1 s ready).
 */
class ReadyToMoveTest {
    private val band = FaceName(turnedBottle().faces.single { it.surface is BSplineSurface }.name.value)

    /** What [step] made ready itself, and what it moved [body] to. */
    private fun readiedBy(step: () -> Body): Pair<Long, Body> {
        val before = MoveWork.sidesReadied
        return step().let { moved -> MoveWork.sidesReadied - before to moved }
    }

    private fun Body.moved(by: Double) = Shells.moveFace(this, band, by).orThrow()

    /** Whether [a] and [b] are the same body: every corner where it is, and the volume, bit for bit. */
    private fun assertSame(a: Body, b: Body, what: String) {
        assertEquals(a.vertices.map { it.position }, b.vertices.map { it.position }, "$what: corners")
        assertEquals(checkedProperties(a).volume, checkedProperties(b).volume, "$what: volume")
    }

    @Test
    fun theFirstStepMadeReadyOnTheHandleMakesNothingReadyAndMovesAsAlone() {
        val body = turnedBottle()
        assertTrue(body.readyToMove(band, 0.0) { true })
        val (readied, moved) = readiedBy { body.moved(MOVE) }
        assertEquals(0, readied, "the bands beside made ready on the handle, not at the first step")
        assertSame(turnedBottle().moved(MOVE), moved, "the first step")
        assertSame(turnedBottle().moved(-MOVE), body.moved(-MOVE), "the first step in")
    }

    @Test
    fun aStepPastWhereTheWallsRunOnFurtherIsMadeReadyBeforeTheDragComesThere() {
        val body = turnedBottle()
        val past = body.runOnFurtherPast(MOVE)
        assertTrue(past > MOVE && past.isFinite(), "the band's wall runs on further past $past")
        val beyond = past * BEYOND
        body.moved(MOVE)
        val (cold, _) = readiedBy { turnedBottle().moved(beyond) }
        assertTrue(cold > 0, "a step past there makes the bands beside ready anew")
        assertTrue(body.readyToMove(band, MOVE) { true })
        val (readied, moved) = readiedBy { body.moved(beyond) }
        assertEquals(0, readied, "made ready as the drag came near")
        assertSame(turnedBottle().moved(beyond), moved, "the step past")
    }

    @Test
    fun aRangeWorkedOutAfterKeepsWhatTheFirstStepWasMadeReadyWith() {
        // A range's trial moves run the walls on to many reaches; what a drag's first step takes is still kept.
        val body = turnedBottle()
        body.readyToMove(band, 0.0) { true }
        val range = Shells.moveRange(body, band)
        assertTrue(abs(range.start) > MOVE && range.endInclusive > MOVE, "the band moves both ways: $range")
        assertEquals(0, readiedBy { body.moved(MOVE) }.first, "made ready anew after the range")
    }

    @Test
    fun aPreparationDroppedMovesNothingAndKeepsNothing() {
        val body = turnedBottle()
        val begun = MoveWork.begun
        assertFalse(body.readyToMove(band, 0.0) { false }, "dropped as the pointer left the handle")
        assertEquals(begun, MoveWork.begun, "no move begun")
        assertTrue(readiedBy { body.moved(MOVE) }.first > 0, "the first step makes its own ready")
    }

    private companion object {
        const val MOVE = 0.05

        // How far past where the walls run on further the step goes, as a share of that: within the next reach.
        const val BEYOND = 1.2
    }
}
