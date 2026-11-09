package dittocad.ui

import dittocad.model.document.Part
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The desktop's engine thread: the UI thread never waits longer than a frame, and only the latest result is shown. */
class EngineThreadTest {
    // What the engine hands to the UI thread, run here when the test says.
    private val handed = LinkedBlockingQueue<() -> Unit>()
    private val engine = EngineThread(deliver = handed::put, patience = 20.milliseconds)

    private fun runHanded(count: Int) = repeat(count) { checkNotNull(handed.poll(5, TimeUnit.SECONDS)) { "nothing was handed over" }() }

    @Test
    fun aQuickResultIsShownBeforeTheEditReturns() {
        // Patient enough for a busy machine: what is tested is that a result within the patience is shown at once.
        val patient = EngineThread(deliver = handed::put, patience = 5.seconds)
        var shown: Int? = null
        patient.run({ 42 }) { shown = it }
        assertEquals(42, shown)
        assertTrue(handed.isEmpty())
    }

    @Test
    fun aSlowResultLeavesTheUiThreadFreeAndIsHandedOverWhenItComes() {
        val release = CountDownLatch(1)
        var shown: Int? = null
        val start = TimeSource.Monotonic.markNow()
        engine.run({
            release.await()
            7
        }) { shown = it }
        assertTrue(start.elapsedNow() < 1.seconds, "the edit returned after ${start.elapsedNow()}")
        assertEquals(null, shown, "not before it is done")
        release.countDown()
        runHanded(1)
        assertEquals(7, shown)
    }

    @Test
    fun onlyTheLatestOfSeveralEditsIsShownAndThoseNeverStartedAreSkipped() {
        val release = CountDownLatch(1)
        val ran = mutableListOf<String>()
        val shown = mutableListOf<String>()
        engine.run({
            release.await()
            "first".also(ran::add)
        }, shown::add)
        engine.run({ "second".also(ran::add) }, shown::add)
        engine.run({ "third".also(ran::add) }, shown::add)
        release.countDown()
        // Only the third is handed over: the first was superseded while it ran, and the second never ran.
        runHanded(1)
        assertEquals(listOf("first", "third"), ran)
        assertEquals(listOf("third"), shown)
        assertEquals(null, handed.poll(100, TimeUnit.MILLISECONDS), "nothing else is handed over")
    }

    @Test
    fun aFailureInTheEngineIsRaisedOnTheUiThread() {
        val release = CountDownLatch(1)
        engine.run({
            release.await()
            error("the kernel failed")
        }) { }
        release.countDown()
        val raised = assertFailsWith<IllegalStateException> { runHanded(1) }
        assertEquals("the kernel failed", raised.message)
    }

    @Test
    fun aSessionChangesItsDocumentAtOnceAndItsEvaluationWhenTheEngineIsDone() {
        val immediate = EngineThread(deliver = handed::put, patience = 0.milliseconds)
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = immediate)
        val before = session.evaluation
        session.change(Part())
        assertEquals(Part(), session.document, "the edit shows at once")
        if (session.evaluating) {
            assertTrue(session.evaluation === before, "the last result stays until the edit's own comes")
            runHanded(1)
        }
        assertTrue(!session.evaluating)
        assertTrue(session.evaluation.bodies.isEmpty(), "the empty part's own result")
    }
}
