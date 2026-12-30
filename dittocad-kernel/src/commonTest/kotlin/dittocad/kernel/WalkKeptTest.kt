package dittocad.kernel

import dittocad.kernel.construct.FaceWalk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where a face's walk finds its faces change is the same for every limit past it, so each step of a drag keeps it from
 * the step before (a flat face of the Wabeco base plate asked
 * 22 trial moves at every 0.02 mm step, the place found anew each time).
 */
class WalkKeptTest {
    private val change = 0.0137
    private val scale = 120.0

    private fun foundBy(limit: Double): Pair<FaceWalk.Found, Int> {
        var asked = 0
        val found = FaceWalk.lastThat(limit, scale) {
            asked++
            it < change
        }
        return found to asked
    }

    @Test
    fun theChangeIsFoundAtOnePlaceForEveryStepOfADrag() {
        val steps = (1..20).map { foundBy(0.02 * it).first }
        assertEquals(1, steps.map { it.value }.distinct().size, "one place for every step: ${steps.map { it.value }.distinct()}")
        assertTrue(steps.none { it.open }, "none ended by its limit")
        assertTrue(steps.first().value < change && change - steps.first().value <= FaceWalk.RESOLUTION, "within a micrometre short of it")
    }

    @Test
    fun aSearchPastTheSizeEndedByItsLimitIsOpen() {
        val found = FaceWalk.lastThat(scale * 3, scale) { it < scale * 2.5 }
        assertTrue(found.open, "the change lies between the last place doubled and the limit")
        val further = FaceWalk.lastThat(scale * 5, scale) { it < scale * 2.5 }
        assertFalse(further.open, "past the next doubling it does not")
    }

    @Test
    fun whatHoldsAgainPastTheLimitIsNeverFound() {
        val found = FaceWalk.lastThat(0.05, scale) { it < 0.01 || it > 0.029 }
        assertTrue(found.value < 0.05, "short of the limit: ${found.value}")
    }
}
