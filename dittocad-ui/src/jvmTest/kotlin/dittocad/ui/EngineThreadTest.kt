package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The desktop's engine thread: the UI thread never waits longer than a frame, and only the latest result is shown. The
 * engine's work is stepped through on the test's own thread, so what each test sees never depends on how busy the
 * machine is.
 */
class EngineThreadTest {
    // What the engine hands to the UI thread, and the engine's work not yet run: each runs when the test says.
    private val handed = ArrayDeque<() -> Unit>()
    private val waiting = ArrayDeque<Runnable>()
    private val engine = EngineThread(deliver = handed::addLast, engine = Executor(waiting::addLast))

    // Each engine a test made, its threads stopped once it ends.
    private val made = mutableListOf(engine)

    @AfterTest
    fun closeEngines() = made.forEach(EngineThread::close)

    /** Runs the engine's work in the order it was asked for, and what that work asks for in turn. */
    private fun runEngine() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
    }

    /** Runs on the UI thread what the engine handed over. */
    private fun runHanded() {
        while (handed.isNotEmpty()) handed.removeFirst()()
    }

    @Test
    fun aResultDoneBeforeTheRunReturnsIsShownAtOnce() {
        val atOnce = EngineThread(deliver = handed::addLast, engine = Executor(Runnable::run)).also(made::add)
        var shown: Int? = null
        atOnce.run({ 42 }) { shown = it.getOrThrow() }
        assertEquals(42, shown)
        assertTrue(handed.isEmpty(), "nothing is left to hand over")
    }

    @Test
    fun aDragsStepNeverHoldsTheUiThreadEvenWhenItsResultIsReadyAtOnce() {
        val atOnce = EngineThread(deliver = handed::addLast, engine = Executor(Runnable::run)).also(made::add)
        var shown: Int? = null
        atOnce.runApart({ 42 }) { shown = it.getOrThrow() }
        assertNull(shown, "handed over, not waited for")
        runHanded()
        assertEquals(42, shown)
    }

    /**
     * The warm-up's model is evaluated on the engine's thread, the window left free, and neither supersedes the file
     * opened meanwhile nor is superseded by it: the file's model is shown, and the warm-up has its own to compose.
     */
    @Test
    fun aWarmUpRunsOnTheEngineAndNeitherSupersedesNorIsSuperseded() {
        val shown = mutableListOf<String>()
        engine.run({ "file" }) { shown += it.getOrThrow() }
        engine.warming.run({ "warm-up" }) { shown += it.getOrThrow() }
        engine.run({ "second file" }) { shown += it.getOrThrow() }
        assertTrue(shown.isEmpty(), "nothing is evaluated on the window's thread")
        runEngine()
        runHanded()
        assertEquals(listOf("warm-up", "second file"), shown, "the warm-up superseded the second file, or was superseded")
    }

    @Test
    fun aSlowResultLeavesTheUiThreadFreeAndIsHandedOverWhenItComes() {
        var shown: Int? = null
        engine.run({ 7 }) { shown = it.getOrThrow() }
        assertNull(shown, "the edit returns before the engine has run it")
        runEngine()
        assertNull(shown, "the engine hands it over rather than show it from its own thread")
        assertEquals(1, handed.size)
        runHanded()
        assertEquals(7, shown)
    }

    @Test
    fun onlyTheLatestOfSeveralEditsIsShownAndThoseNeverStartedAreSkipped() {
        val ran = mutableListOf<String>()
        val shown = mutableListOf<String>()
        engine.run({
            // Two more edits are asked for while the first runs.
            engine.run({ "second".also(ran::add) }, { shown += it.getOrThrow() })
            engine.run({ "third".also(ran::add) }, { shown += it.getOrThrow() })
            "first".also(ran::add)
        }, { shown += it.getOrThrow() })
        runEngine()
        assertEquals(listOf("first", "third"), ran, "the second never ran: the third superseded it before it started")
        assertEquals(1, handed.size, "only the third is handed over: the first was superseded while it ran")
        runHanded()
        assertEquals(listOf("third"), shown)
    }

    /** An edit taken back while the kernel works on it stops there, instead of holding up what comes after it. */
    @Test
    fun whatIsDroppedStopsWhereTheKernelIsAndIsNeverHandedOver() {
        val shown = mutableListOf<String>()
        var steps = 0
        engine.run({
            repeat(1000) {
                steps++
                if (it == 1) engine.drop()
                intersect(Cylinder(Frame.WORLD, 5.0), Cylinder(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 3.0 + it * 1e-3), Tolerance.DEFAULT)
            }
            "taken back"
        }, { shown += it.getOrThrow() })
        engine.runApart({ "a step never started" }, { shown += it.getOrThrow() })
        engine.drop()
        engine.run({ "as it was" }, { shown += it.getOrThrow() })
        runEngine()
        runHanded()
        assertTrue(steps < 1000, "it stopped after $steps")
        assertEquals(listOf("as it was"), shown)
    }

    @Test
    fun anEditStillWorkedOutCanBeTakenBackAndTheTakingBackItselfCannot() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val session = Session(block, "block", evaluations = engine)
        runEngine()
        runHanded()
        assertFalse(session.canStop, "nothing is worked out")
        session.update(block.features.first().id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "35 mm")) }
        assertTrue(session.canStop)
        session.stopWorking()
        assertEquals(block, session.part)
        assertFalse(session.canStop, "only what it stood at before is worked out")
        runEngine()
        runHanded()
        assertFalse(session.evaluating)
    }

    @Test
    fun aDragsStepUnderWayWhenTheNextComesIsStillHandedOverButOneNotStartedIsSkipped() {
        val ran = mutableListOf<String>()
        val shown = mutableListOf<String>()
        engine.runApart({
            // Two more steps come while the first runs.
            engine.runApart({ "second".also(ran::add) }, { shown += it.getOrThrow() })
            engine.runApart({ "third".also(ran::add) }, { shown += it.getOrThrow() })
            "first".also(ran::add)
        }, { shown += it.getOrThrow() })
        runEngine()
        assertEquals(listOf("first", "third"), ran, "one step at a time, the newest next: the second never ran")
        runHanded()
        assertEquals(listOf("first", "third"), shown, "the first, newer than what was shown, then the newest")
    }

    @Test
    fun aResultSupersededAfterItWasHandedOverIsNotShown() {
        val shown = mutableListOf<String>()
        engine.run({ "first" }, { shown += it.getOrThrow() })
        runEngine()
        engine.run({ "second" }, { shown += it.getOrThrow() })
        runHanded()
        assertEquals(emptyList(), shown, "the first's hand-over comes after the second was asked for")
        runEngine()
        runHanded()
        assertEquals(listOf("second"), shown)
    }

    @Test
    fun aFaultInTheEngineIsHandedOverAsItsResultIs() {
        var ended: Result<Int>? = null
        engine.run<Int>({ error("the kernel stopped") }) { ended = it }
        runEngine()
        runHanded()
        assertEquals("the kernel stopped", assertIs<IllegalStateException>(ended?.exceptionOrNull()).message)
    }

    @Test
    fun whatIsNoExceptionIsRaisedOnTheUiThread() {
        engine.run<Int>({ throw OutOfMemoryError("no memory left") }) { }
        runEngine()
        assertEquals("no memory left", assertFailsWith<OutOfMemoryError> { runHanded() }.message)
    }

    @Test
    fun aSessionWhoseEvaluationAFaultStopsIsNoLongerEvaluatingAndSaysWhy() {
        val stopping = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) =
                done(Result.failure(IllegalStateException("the kernel stopped")))
        }
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = stopping)
        assertTrue(!session.evaluating, "the evaluation is over")
        assertNull(session.loading, "and so is the opening")
        val failure = session.failures().single()
        assertEquals("The part failed", failure.what)
        assertEquals("it could not be evaluated: the kernel stopped", failure.why)
    }

    @Test
    fun anEditAFaultStopsLeavesTheLastResultAndTheNextGoodOneClearsWhatItSaid() {
        var faulty = false
        val attimes = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) =
                done(if (faulty) Result.failure(IllegalStateException("the kernel stopped")) else ended(work))
        }
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = attimes)
        val before = session.evaluation
        faulty = true
        session.change(Part())
        assertTrue(!session.evaluating)
        assertTrue(session.evaluation === before, "the last result stays")
        assertEquals("it could not be evaluated: the kernel stopped", session.failures().single().why)
        faulty = false
        session.undo()
        assertTrue(session.failures().none { it.why?.startsWith("it could not be evaluated") == true })
    }

    @Test
    fun aSessionChangesItsDocumentAtOnceAndItsEvaluationWhenTheEngineIsDone() {
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = engine)
        val before = session.evaluation
        session.change(Part())
        assertEquals(Part(), session.part, "the edit shows at once")
        assertTrue(session.evaluating)
        assertTrue(session.evaluation === before, "the last result stays until the edit's own comes")
        runEngine()
        runHanded()
        assertTrue(!session.evaluating)
        assertTrue(session.evaluation.bodies.isEmpty(), "the empty part's own result")
    }

    @Test
    fun closedItsThreadsStop() {
        val engineRuns = Executors.newSingleThreadExecutor()
        val besides = Executors.newSingleThreadExecutor()
        val behind = Executors.newSingleThreadExecutor()
        val opening = Executors.newSingleThreadExecutor()
        val threads = listOf(engineRuns, besides, behind, opening)
        EngineThread(deliver = handed::addLast, engine = engineRuns, besides = besides, behind = behind, opening = opening).close()
        assertTrue(threads.all { it.isShutdown }, "each of its threads stopped")
    }

    @Test
    fun theWorkRunsOnTheEnginesOwnThread() {
        val handedOver = LinkedBlockingQueue<() -> Unit>()
        val ownThread = EngineThread(deliver = handedOver::put).also(made::add)
        var ranOn: String? = null
        ownThread.run({ Thread.currentThread().name }) { ranOn = it.getOrThrow() }
        // Shown at once, or handed over when it comes, however busy the machine is.
        if (ranOn == null) handedOver.take()()
        assertEquals(EngineThread.ENGINE, ranOn)
    }

    @Test
    fun theThreadsBehindKeepNoKnotOfWorkDone() {
        val handedOver = LinkedBlockingQueue<() -> Unit>()
        val ownThreads = EngineThread(deliver = handedOver::put).also(made::add)
        val kept = mutableListOf<Long>()
        // Two cylinders crossing: their meeting is traced, and the trace is kept for the asks after while the work goes on.
        val traced = {
            val upright = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), 5.0)
            intersect(upright, Cylinder(Frame.fromZ(Vec3(0.0, 1.0, 0.0), Vec3.X), 3.0), Tolerance.DEFAULT)
            knotsKeptLately()
        }
        val asked = listOf<((() -> Long), (Long) -> Unit) -> Unit>(ownThreads::runBehind, ownThreads::runOpeningBehind)
        for (run in asked) {
            run(traced) { kept += it }
            run({ knotsKeptLately() }) { kept += it }
            // Each handed over as it comes, however busy the machine is.
            repeat(2) { handedOver.take()() }
        }
        assertTrue(kept[0] > 0L && kept[2] > 0L, "the traced curves are kept while the work goes on: $kept")
        assertEquals(listOf(0L, 0L), listOf(kept[1], kept[3]), "nothing of a piece is kept once it is done")
    }

    /**
     * Work behind the window, as the collision search, never holds what waits for the window to be quiet: the window
     * is quiet while it runs, though not idle, and it ends, as idle, once handed back.
     */
    @Test
    fun workBehindTheWindowLeavesItQuietButNotIdle() {
        val behindWork = ArrayDeque<Runnable>()
        val withBehind = EngineThread(
            deliver = handed::addLast,
            engine = Executor(waiting::addLast),
            behind = Executor(behindWork::addLast),
        )
            .also(made::add)
        val quietBefore = OffWindow.quiet
        val idleBefore = OffWindow.idle
        withBehind.runBehind({ 1 }) { }
        assertEquals(quietBefore, OffWindow.quiet, "work behind leaves the window as quiet as it was")
        assertTrue(!OffWindow.idle, "but not idle while it runs")
        val seen = OffWindow.endings
        while (behindWork.isNotEmpty()) behindWork.removeFirst().run()
        runHanded()
        assertTrue(OffWindow.awaitEnding(seen), "a piece that ended before the wait is an ending, never nothing left")
        assertTrue(OffWindow.endings > seen, "its end is an ending")
        assertEquals(idleBefore, OffWindow.idle, "and the window as idle as before")
    }
}
