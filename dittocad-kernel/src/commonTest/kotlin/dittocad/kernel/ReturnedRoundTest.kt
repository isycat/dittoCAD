package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ReturnedRound
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReturnedRoundTest {
    private val sharp = box(40.0, 30.0, 20.0)
    private val upright = sharp.edges.single { it.midpoint == Vec3(0.0, 0.0, 10.0) }
    private val cornered = Blends.fillet(sharp, listOf(upright), 6.0, "corner").orThrow()
    private val fit = Tolerance.DEFAULT

    @Test
    fun theOriginalRoundFitsAfterTheFarWallMoves() {
        val longer = box(80.0, 30.0, 20.0)
        val rounds = Rounds.withSwept(cornered)
        val restored = assertNotNull(ReturnedRound(longer, cornered, fit).restore(rounds))
        val expected = cornered.properties.volume + longer.properties.volume - sharp.properties.volume
        assertNear(expected, checkedProperties(restored).volume)
        assertTrue(restored.faceCalled(rounds.single().face) === cornered.faceCalled(rounds.single().face))
    }

    @Test
    fun aShiftedWallOrAmbiguousEdgeDoesNotTakeTheOldPatch() {
        val shifted = box(40.0, 30.0, 20.0, Vec3.X)
        val rounds = Rounds.withSwept(cornered)
        assertNull(ReturnedRound(shifted, cornered, fit).restore(rounds))
        val other = box(40.0, 30.0, 20.0, Vec3.X * 80.0)
        val ambiguous = Body(sharp.faces + other.faces)
        assertNull(ReturnedRound(ambiguous, cornered, fit).restore(rounds))
    }

    @Test
    fun theRimAndItsTurnReadOnlyTheirIncomingEdges() {
        val top = cornered.faces.single { it.name == FaceName("box.top") }
        val run = top.edges.filter { it.curve is Circle || it.midpoint.x == 0.0 || it.midpoint.y == 0.0 }
        val rimmed = Blends.fillet(cornered, run, 2.0, "rim").orThrow()
        val chain = Rounds.withSwept(rimmed).filter { it.face.value.startsWith("rim") }
        assertEquals(3, chain.size)
        fun reads(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(60.0 + it * 2.0, 0.0, 0.0), "other$it") }
            val body = Body(cornered.faces + others.flatMap { it.faces })
            val before = RoundWork.returnedEdges
            val result = assertNotNull(ReturnedRound(body, rimmed, fit).restore(chain))
            assertNear(rimmed.properties.volume + count, result.properties.volume)
            return RoundWork.returnedEdges - before
        }
        assertEquals(6L, reads(10))
        assertEquals(6L, reads(1000))
    }
}
