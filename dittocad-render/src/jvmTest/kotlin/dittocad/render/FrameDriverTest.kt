package dittocad.render

import kotlin.test.Test
import kotlin.test.assertEquals

/** Frames presented for the states a window shows, counted: one for each change, none for a state shown again. */
class FrameDriverTest {
    /** The tasks given to the presenting thread, run when the test says so. */
    private val tasks = ArrayDeque<Runnable>()
    private val presented = mutableListOf<String>()
    private var ready = true
    private val driver = FrameDriver<String>(tasks::addLast, { a, b -> a == b }) { state ->
        if (ready) presented += state
        ready
    }

    private fun runTasks() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }

    @Test
    fun eachChangeIsPresentedOnceAndAStateShownAgainIsNot() {
        driver.show("a")
        runTasks()
        repeat(5) { driver.show("a") }
        runTasks()
        driver.show("b")
        runTasks()
        driver.show("b")
        runTasks()
        assertEquals(listOf("a", "b"), presented)
        assertEquals(2, driver.presents, "presents")
        assertEquals(2, driver.changes, "changes")
    }

    @Test
    fun statesArrivingFasterThanFramesPresentOnlyTheLast() {
        // A thousand states before the presenting thread runs once, as a fast mouse sends them.
        repeat(1000) { driver.show("state $it") }
        assertEquals(1, tasks.size, "one task however many states arrive")
        runTasks()
        assertEquals(listOf("state 999"), presented)
        assertEquals(1, driver.presents, "presents")
    }

    @Test
    fun aStateGivenWhileAFrameIsPresentedIsPresentedNext() {
        lateinit var looping: FrameDriver<String>
        looping = FrameDriver(tasks::addLast, { a, b -> a == b }) { state ->
            presented += state
            // The window moves on while the first frame is being presented.
            if (state == "first") looping.show("second")
            true
        }
        looping.show("first")
        assertEquals(1, tasks.size, "one task")
        runTasks()
        assertEquals(listOf("first", "second"), presented)
        assertEquals(2, looping.presents, "presents")
    }

    @Test
    fun aStateThatCouldNotBePresentedIsPresentedWhenShownAgain() {
        ready = false
        driver.show("a")
        runTasks()
        assertEquals(0, driver.presents, "nothing to present on yet")
        ready = true
        driver.show("a")
        runTasks()
        assertEquals(listOf("a"), presented)
    }

    /** The window draws before its surface exists, and may not draw again: the surface, once there, asks for the frame. */
    @Test
    fun aStateShownBeforeThereIsASurfaceIsPresentedWhenTheSurfaceAsks() {
        ready = false
        driver.show("a")
        runTasks()
        assertEquals(0, driver.presents, "nothing to present on yet")
        ready = true
        driver.again()
        runTasks()
        assertEquals(listOf("a"), presented)
        assertEquals(1, driver.changes, "one change")
        driver.show("a")
        runTasks()
        assertEquals(1, driver.presents, "presented once, and not again for the same state")
    }

    @Test
    fun theLastStateIsPresentedAgainWhenTheSurfaceLostIt() {
        driver.show("a")
        runTasks()
        driver.again()
        runTasks()
        assertEquals(listOf("a", "a"), presented)
        assertEquals(1, driver.changes, "changes")
    }
}
