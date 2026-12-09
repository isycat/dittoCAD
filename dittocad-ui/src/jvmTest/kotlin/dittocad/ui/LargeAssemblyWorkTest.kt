package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.exchange.fileText
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordedEvent
import jdk.jfr.consumer.RecordingFile
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

/**
 * The window's work in each phase of using a large file, as the orbit check runs them on the PC, counted frame by frame
 * in bytes, never timed: opening, clicking faces as the pointer sweeps the model, a chamfer's size changed while the
 * view turns, and a flat face dragged while it turns. Run only on a file given it, never in the suite
 * (`gradlew :dittocad-ui:jvmTest --tests '*LargeAssemblyWorkTest*' -PassemblyFile=<step>`). For each phase,
 * build/large-assembly-work.md says where its costliest frame's bytes went, as a recording sampled what the window
 * made, and where the window's thread was found working over the phase, as the recording sampled it every millisecond.
 */
@OptIn(ExperimentalTestApi::class)
@Alone
@AssemblyProbe
class LargeAssemblyWorkTest {
    @Test
    fun theWindowsWorkInEachPhaseOfALargeFileCounted() {
        val file = File(checkNotNull(System.getProperty("dittocad.assemblyFile")) { "no file given: -PassemblyFile=<file>" })
        val reading = System.nanoTime()
        // A STEP file's solids read with it are handed to the window, as the app hands them: none read again.
        val opened = if (file.name.endsWith(".dittocad")) {
            OpenedStep(DocumentFormat.decode(file.readText()))
        } else {
            StepDocuments.read(fileText(file.readBytes()), file.name)
        }
        val document = opened.document
        val read = (System.nanoTime() - reading) / NANOS_PER_MILLI
        val report = StringBuilder("# The window's work using ${file.name}, ${document.parts.size} parts\n\n")
        report.appendLine("Read into a document in $read ms, before the window opened it.\n")
        report.append(worked(document, file.nameWithoutExtension, openingOnly = false, opened.solids))
        if (!file.name.endsWith(".dittocad")) report.append(reopened(document, file.nameWithoutExtension))
        File("build/large-assembly-work.md").writeText(report.toString())
        println(report)
    }

    /**
     * [document] saved as a .dittocad and that file opened, as the owner opens what she saved: how long saving and reading
     * took, and the opening phase's report. In the same run as the STEP file's, so what the run made ready, its code
     * compiled included, is ready for it too.
     */
    private fun reopened(document: Document, title: String): String = buildString {
        val saved = Files.createTempFile(title, ".dittocad")
        try {
            val saving = System.nanoTime()
            saved.toFile().writeText(DocumentFormat.encode(document))
            val save = (System.nanoTime() - saving) / NANOS_PER_MILLI
            val reading = System.nanoTime()
            val read = DocumentFormat.decode(saved.toFile().readText())
            val took = (System.nanoTime() - reading) / NANOS_PER_MILLI
            appendLine("# Saved as a .dittocad of ${Files.size(saved) / KB} KB and opened again\n")
            appendLine("Saved in $save ms; read into a document in $took ms, before the window opened it.\n")
            append(worked(read, title, openingOnly = true))
        } finally {
            Files.deleteIfExists(saved)
        }
    }

    /** The window's work on [document], opened in a window of its own: its opening alone where [openingOnly], else every phase. */
    private fun worked(document: Document, title: String, openingOnly: Boolean, read: Evaluator? = null): String {
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val behind = Watched()
        val engine = EngineThread(deliver = { handed.add(it) }, behind = behind)
        val report = StringBuilder()
        uiTest {
            lateinit var session: Session
            val counter = Counter(this, handed) { !session.evaluating && behind.idle }
            val recording = Recording().apply {
                enable(ALLOCATIONS).with("throttle", "100000/s")
                enable(SAMPLES).withPeriod(Duration.ofMillis(1))
                start()
            }
            // Timed from the window taking the document: the session starts evaluating it as it is made.
            val opened = opening(counter, { session }) {
                session = Session(document, title, null, engine, read = read)
                session.view.enterPart(null)
                Workspace(session).let { workspace -> setContent { DittoScreen(workspace) } }.also { waitForIdle() }
            }
            val phases = if (openingOnly) {
                listOf(opened)
            } else {
                listOfNotNull(
                    opened,
                    clickingFaces(counter),
                    chamferWhileTurning(counter, session),
                    faceDragWhileTurning(counter, session),
                ).also {
                    if (it.size < PHASES) report.appendLine("No chamfer or no face drag: no part took one on its first faces.\n")
                }
            }
            recording.stop()
            val sampled = Files.createTempFile("large", ".jfr").also { recording.dump(it) }.also { recording.close() }
            val events = RecordingFile.readAllEvents(sampled)
            Files.deleteIfExists(sampled)
            val windows = counter.windowIds.toSet()
            phases.forEach { report.append(it.reported(events, windows)) }
        }
        engine.close()
        return report.toString()
    }

    /** Frames until the file has opened, what it evaluates has settled and the work behind the engine is done. */
    private fun opening(counter: Counter, session: () -> Session, open: () -> Unit) = counter.phase("opening") {
        val start = System.nanoTime()
        open()
        var shown: Long? = null
        val after = settled(start) {
            if (shown == null && session().scene.faces.isNotEmpty()) shown = System.nanoTime() - start
            session().scene.faces.isNotEmpty()
        }
        // Timed, as a report of where opening goes, never as a test: what the owner waits for.
        note = "The model first drawn ${(shown ?: 0) / NANOS_PER_MILLI} ms after the window took the document; $after.\n"
        everyThread = true
    }

    /** The pointer swept over the model, a click every [CLICK_FRAMES] frames, as the orbit check sweeps it. */
    private fun clickingFaces(counter: Counter): Phase {
        val view = counter.test.onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val swept = { frame: Int ->
            val turn = frame * SWEEP_STEP
            Offset(size.width * (HALF + SWEEP_REACH * cos(turn)), size.height * (HALF + SWEEP_REACH * sin(turn * SWEEP_RATIO)))
        }
        return counter.phase("clicking faces") {
            repeat(FRAMES) { at ->
                view.performMouseInput {
                    moveTo(swept(at))
                    if (at % CLICK_FRAMES == 0) click(swept(at))
                }
                frame()
            }
            note = settled() + "\n"
        }
    }

    /** A chamfer's size changed every other frame as one drag while the view turns, as the orbit check changes it. */
    private fun chamferWhileTurning(counter: Counter, session: Session): Phase? {
        val chamfer = chamferInSomePart(session) { counter.frame() } ?: return null
        return counter.phase("editing a chamfer while turning") {
            val taken = Collections.newSetFromMap(IdentityHashMap<Evaluated, Boolean>()).apply { add(session.evaluated) }
            val drawn = Collections.newSetFromMap(IdentityHashMap<Drawing, Boolean>()).apply { add(session.view.drawing) }
            session.beginGesture()
            repeat(FRAMES) { at ->
                session.view.camera = session.view.camera.orbited(ORBIT_STEP, 0.0)
                if (at % 2 == 0) {
                    val size = "%.2f mm".format(CHAMFER_SMALLEST + CHAMFER_STEP * (at / 2 % CHAMFER_SIZES))
                    session.update(chamfer) { feature ->
                        (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
                    }
                }
                frame()
                taken.add(session.evaluated)
                drawn.add(session.view.drawing)
            }
            session.endGesture()
            val after = settled {
                taken.add(session.evaluated)
                drawn.add(session.view.drawing)
                true
            }
            resultsTaken(taken.size - 1, drawn.size - 1)
            note += "; $after"
            // The engine's work for each step too, and its tasks': where an edit's wait goes.
            everyThread = true
        }
    }

    /**
     * A flat face of the part last opened dragged a little further every other frame as one drag while the view turns,
     * then frames until the engine has caught up: the engine's work for each step of a face drag on a large file.
     */
    private fun faceDragWhileTurning(counter: Counter, session: Session): Phase? {
        val part = session.active.takeIf { session.view.inPart } ?: return null
        val face = session.view.shown.bodies.filter { session.view.drawing.partOf(it.id) == part }.firstNotNullOfOrNull { shown ->
            shown.body.faces.firstOrNull { it.surface is Plane }?.let { FaceKey(shown.id, it) }
        } ?: return null
        session.view.select(face)
        counter.frame()
        return counter.phase("dragging a face while turning") {
            val taken = Collections.newSetFromMap(IdentityHashMap<Evaluated, Boolean>()).apply { add(session.evaluated) }
            val drawn = Collections.newSetFromMap(IdentityHashMap<Drawing, Boolean>()).apply { add(session.view.drawing) }
            session.beginGesture()
            repeat(FRAMES) { at ->
                session.view.camera = session.view.camera.orbited(ORBIT_STEP, 0.0)
                if (at % 2 == 0) session.dragPickedFace(FACE_STEP)
                frame()
                taken.add(session.evaluated)
                drawn.add(session.view.drawing)
            }
            session.endGesture()
            val after = settled {
                taken.add(session.evaluated)
                drawn.add(session.view.drawing)
                true
            }
            resultsTaken(taken.size - 1, drawn.size - 1)
            note += "; $after"
            everyThread = true
        }
    }

    /** The window's frames, each with the engine's results handed over first, as the app's are, its bytes counted. */
    private inner class Counter(
        val test: ComposeUiTest,
        private val handed: ConcurrentLinkedQueue<() -> Unit>,
        private val calm: () -> Boolean,
    ) {
        private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

        // The window's threads, the test's own and AWT's, found once: found by every count, that was counted.
        val windowIds = (listOf(Thread.currentThread().threadId()) + windowThreads()).toLongArray()
        private val allocated = { threads.getThreadAllocatedBytes(windowIds).filter { it > 0 }.sum() }
        private var frames: MutableList<Pair<Long, Pair<Instant, Instant>>>? = null

        /** Whether the engine has handed the window anything it has not taken yet. */
        val handing: Boolean get() = handed.isNotEmpty()

        fun frame(): Long {
            val began = Instant.now()
            val before = allocated()
            generateSequence { handed.poll() }.forEach { it() }
            test.mainClock.advanceTimeByFrame()
            test.waitForIdle()
            val bytes = allocated() - before
            frames?.add(bytes to (began to Instant.now()))
            return bytes
        }

        /**
         * Frames until the window and everything behind it is quiet, [QUIET_FRAMES] frames on end where [ready] says so
         * too: nothing handed over untaken, no evaluation under way, and no work behind the engine (the search for
         * collisions, fillets found in a file's solids) running or waiting. Every phase waits for that work alike, so a
         * search that starts late counts in the phase that started it, never in whichever phase it happened to fall
         * (PERF-36: one commit's opening settled after 2.6 to 8.2 s as the collision search fell in it or not). Says how long
         * after [start] it settled.
         */
        fun settled(start: Long = System.nanoTime(), ready: () -> Boolean = { true }): String {
            var quiet = 0
            while (quiet < QUIET_FRAMES) {
                // A frame where something is handed over; waited for where the work behind has not handed it yet.
                if (!handing) OffWindow.awaitAll()
                frame()
                quiet = if (ready() && !handing && calm()) quiet + 1 else 0
            }
            return "settled, the work behind the engine done, after ${(System.nanoTime() - start) / NANOS_PER_MILLI} ms, " +
                "the last $QUIET_FRAMES frames quiet"
        }

        /** What the phase run says of itself, written first in its report. */
        var note = ""

        /**
         * Notes the [count] of the engine's results the window took over the phase's frames, and the [drawings] made for
         * them: the engine runs as it runs, so a phase's bytes are those of as many results as came, and each result's
         * share is what compares runs.
         */
        fun resultsTaken(count: Int, drawings: Int) {
            val bytes = checkNotNull(frames).sumOf { it.first }
            note = "$count results taken, ${if (count > 0) bytes / count / KB else 0} KB a result, $drawings drawings made"
        }

        /** Whether the phase's report tallies the samples of every thread, the engine's and its tasks' too. */
        var everyThread = false

        fun phase(name: String, run: Counter.() -> Unit): Phase {
            frames = mutableListOf()
            note = ""
            everyThread = false
            val began = Instant.now()
            run()
            return Phase(name, checkNotNull(frames), began to Instant.now(), note, everyThread).also { frames = null }
        }
    }

    /** A phase's frames, each's bytes and when it began and ended, and when the phase did. */
    private class Phase(
        val name: String,
        val frames: List<Pair<Long, Pair<Instant, Instant>>>,
        val span: Pair<Instant, Instant>,
        val note: String,
        val everyThread: Boolean,
    ) {
        fun reported(events: List<RecordedEvent>, windows: Set<Long>): String = buildString {
            val bytes = frames.map { it.first }.sorted()
            appendLine("## $name")
            appendLine()
            if (note.isNotEmpty()) appendLine(note)
            if (bytes.isEmpty()) {
                appendLine("No frames.\n")
                return@buildString
            }
            appendLine(
                "${frames.size} frames; the window made ${bytes[bytes.size / 2] / KB} KB in the middle frame, " +
                    "${bytes.last() / KB} KB in the costliest, ${bytes.sum() / KB} KB in all",
            )
            appendLine()
            val costliest = frames.maxBy { it.first }.second
            // A thread's first sample weighs all it made since it began, the file's read included: it is left out.
            val windowMade = events.filter {
                it.eventType.name == ALLOCATIONS && it.thread?.javaThreadId in windows
            }.sortedBy { it.startTime }
            val firsts = windowMade.distinctBy { it.thread?.javaThreadId }.toSet()
            val made = windowMade.filter { it !in firsts && it.within(costliest) }
            appendLine("### Where the costliest frame's bytes went, sampled: ${made.sumOf { it.getLong("weight") } / KB} KB")
            append(tally(made) { it.getLong("weight") / KB })
            // Over the whole phase too: a frame's few samples weigh as much as each made, a phase's many tell more truly.
            val phaseMade = windowMade.filter { it !in firsts && it.within(span) }
            appendLine("### Where the phase's bytes went, sampled: ${phaseMade.sumOf { it.getLong("weight") } / KB} KB")
            append(tally(phaseMade) { it.getLong("weight") / KB })
            val worked = events.filter {
                it.eventType.name == SAMPLES && it.getThread("sampledThread")?.javaThreadId in windows && it.within(span)
            }
            appendLine("### Where the window's thread was found working over the phase: ${worked.size} samples, one a millisecond")
            append(tally(worked) { 1 })
            if (everyThread) {
                // Every thread's, the engine's and its tasks' with the window's: where the wait for the file went.
                val all = events.filter { it.eventType.name == SAMPLES && it.within(span) }
                appendLine("### Where every thread was found working over the phase: ${all.size} samples, each a millisecond of one thread")
                append(tally(all) { 1 })
                val byThread = all.groupingBy { it.getThread("sampledThread")?.javaName ?: "?" }.eachCount()
                val busiest = byThread.entries.sortedByDescending { it.value }.take(SHOWN)
                appendLine("By thread: " + busiest.joinToString { "${it.key} ${it.value}" })
                appendLine()
            }
        }

        fun RecordedEvent.within(span: Pair<Instant, Instant>) = !startTime.isBefore(span.first) && !startTime.isAfter(span.second)

        /** [events] by each of our methods, with all within it and with what it did itself, the most first. */
        fun tally(events: List<RecordedEvent>, weight: (RecordedEvent) -> Long): String = buildString {
            val within = HashMap<String, Long>()
            val own = HashMap<String, Long>()
            events.forEach { event ->
                val ours = event.stackTrace?.frames.orEmpty().map { it.method.type.name to it.method.name }
                    .filter { (type, _) -> type.startsWith("dittocad.") && !type.startsWith(LargeAssemblyWorkTest::class.java.name) }
                    .map { (type, method) -> "${type.substringAfterLast('.')}.$method" }
                ours.distinct().forEach { within.merge(it, weight(event), Long::plus) }
                ours.firstOrNull()?.let { own.merge(it, weight(event), Long::plus) }
            }
            appendLine()
            appendLine("Ours, with all within each:")
            within.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("- ${it.value} ${it.key}") }
            appendLine()
            appendLine("Ours, by what each did itself or in what it called outside ours:")
            own.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("- ${it.value} ${it.key}") }
            appendLine()
        }
    }

    /** A chamfer made as the orbit check makes one: a part opened, a face picked, the chamfer asked for on its edge. */
    private fun chamferInSomePart(session: Session, frame: () -> Unit): FeatureId? {
        for (part in session.document.parts) {
            session.view.enterPart(part.id)
            frame()
            val scene = session.view.shown
            for (shown in scene.bodies.filter { session.view.drawing.partOf(it.id) == part.id }.take(CHAMFER_BODIES)) {
                val faces = shown.body.faces
                val face = faces.firstOrNull { f -> faces.any { o -> o !== f && o.edges.any { it in f.edges } } } ?: continue
                session.view.select(FaceKey(shown.id, face))
                session.chamferPickedEdge(CHAMFER_FIRST)?.let { return it.also { frame() } }
            }
        }
        return null
    }

    private fun windowThreads(): List<Long> = Thread.getAllStackTraces().keys.filter {
        it.name.startsWith("AWT-EventQueue")
    }.map { it.threadId() }

    private companion object {
        const val KB = 1000L
        const val NANOS_PER_MILLI = 1_000_000L
        const val ALLOCATIONS = "jdk.ObjectAllocationSample"
        const val SAMPLES = "jdk.ExecutionSample"
        const val SHOWN = 50
        const val QUIET_FRAMES = 30
        const val FRAMES = 60
        const val PHASES = 4
        const val FACE_STEP = 0.02
        const val CLICK_FRAMES = 12
        const val HALF = 0.5f
        const val SWEEP_REACH = 0.3f
        const val SWEEP_STEP = 0.02f
        const val SWEEP_RATIO = 1.7f
        const val ORBIT_STEP = 0.01
        const val CHAMFER_BODIES = 5
        const val CHAMFER_FIRST = "0.2 mm"
        const val CHAMFER_SMALLEST = 0.2
        const val CHAMFER_STEP = 0.05
        const val CHAMFER_SIZES = 20
    }
}

/**
 * The engine's work behind everything else ([Evaluations.runBehind]) on a thread of its own at the least priority, as
 * the app's, with whether any of it is running or waiting to: the search for collisions and for a file's fillets.
 */
private class Watched : Executor {
    private val on = Executors.newSingleThreadExecutor {
        Thread(it, EngineThread.BEHIND).apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val busy = AtomicInteger()

    /** Whether no work behind runs or waits: what it hands over is handed before it counts as done. */
    val idle: Boolean get() = busy.get() == 0

    override fun execute(command: Runnable) {
        busy.incrementAndGet()
        on.execute {
            try {
                command.run()
            } finally {
                busy.decrementAndGet()
            }
        }
    }
}
