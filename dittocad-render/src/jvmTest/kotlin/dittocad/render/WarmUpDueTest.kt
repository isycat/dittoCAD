package dittocad.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The warm-up is drawn once, before the model's first frame, as soon as the surface shows; never after a model frame. */
class WarmUpDueTest {
    @Test
    fun askedBeforeTheSurfaceShowsItIsDrawnOnceWhenItShows() {
        val due = WarmUpDue()
        due.ask()
        assertFalse(due.take(showing = false), "not while the surface does not show")
        assertFalse(due.settled)
        assertTrue(due.take(showing = true), "drawn as the surface shows")
        assertTrue(due.settled)
        assertFalse(due.take(showing = true), "never twice")
    }

    @Test
    fun askedAfterAModelFrameWasPresentedItIsNeverDrawn() {
        val due = WarmUpDue()
        due.presented()
        due.ask()
        assertFalse(due.take(showing = true), "a model frame was presented first: the first turn is not held up by it")
        assertTrue(due.settled, "nothing is left to wait for")
    }

    @Test
    fun aModelFramePresentedWhileItWaitsForTheSurfaceDropsIt() {
        val due = WarmUpDue()
        due.ask()
        due.presented()
        assertTrue(due.settled)
        assertEquals(false, due.take(showing = true))
    }

    @Test
    fun notAskedItIsNeitherDrawnNorSettled() {
        val due = WarmUpDue()
        due.presented()
        assertFalse(due.take(showing = true))
        assertFalse(due.settled)
    }
}
