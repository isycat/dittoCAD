package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.exchange.fileText
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.exchange.StepDocuments
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A part picked while a large file is still opening, then picked on the model once it has: the window's work counted
 * frame by frame, in bytes, never timed. Run only on a file given it, never in the suite
 * (`gradlew :dittocad-ui:jvmTest --tests '*PartClickWhileOpeningTest*' -PassemblyFile=<step> -PclickPart=<part name>`):
 * the reference RC buggy froze when its part alvaz:1 was clicked soon after it opened (2026-11-19). The evaluation runs on
 * the engine's own thread, as in the app, its results handed to the window between frames. What it found goes to
 * build/part-click-cost.md, with where the costliest frame's work went, as a recording of the window's allocations sampled it.
 */
@OptIn(ExperimentalTestApi::class)
@Alone
@ClickProbe
class PartClickWhileOpeningTest {
    private val handed = LinkedBlockingQueue<() -> Unit>()
    private val engine = EngineThread(deliver = { handed.add(it) })

    @AfterTest
    fun closeEngine() = engine.close()

    @Test
    fun aPartPickedWhileALargeFileOpensCostsTheWindowLittle() {
        val file = File(checkNotNull(System.getProperty("dittocad.assemblyFile")) { "no file given: -PassemblyFile=<file>" })
        val name = checkNotNull(System.getProperty("dittocad.clickPart")) { "no part given: -PclickPart=<name>" }
        val document = StepDocuments.read(fileText(file.readBytes()), file.name).document
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val report = StringBuilder()
        uiTest {
            val session = Session(document, file.nameWithoutExtension, null, engine)
            session.view.enterPart(null)
            // Made once, outside the composition: made within it, each composition of the whole app made it again.
            Workspace(session).let { workspace -> setContent { DittoScreen(workspace) } }.also { waitForIdle() }
            // The window's threads, the test's own and AWT's, found once: found by every stack at each count, that was counted.
            val windowIds = (listOf(Thread.currentThread().threadId()) + windowThreads()).toLongArray()
            val allocated = { threads.getThreadAllocatedBytes(windowIds).filter { it > 0 }.sum() }
            // Every part's and assembly's name, written out whole, so the one asked for can be found by its name as the file has it.
            val names = session.document.parts.map { "part ${it.name}" } + session.document.assemblies.map { "assembly ${it.name}" }
            File("build/part-click-names.txt").writeText(names.joinToString("\n"))
            val picked = pickedNamed(session.document, name)
            check(picked != null) {
                "nothing named $name among ${names.size} parts and assemblies of ${file.name}: build/part-click-names.txt"
            }
            val (selection, parts) = checkNotNull(picked)
            // When each frame began and ended, to find the work of the costliest among what the recording sampled.
            val spans = mutableListOf<Pair<Instant, Instant>>()
            fun frame(): Long {
                val began = Instant.now()
                val before = allocated()
                generateSequence { handed.poll() }.forEach { it() }
                mainClock.advanceTimeByFrame()
                waitForIdle()
                spans += began to Instant.now()
                return allocated() - before
            }
            // Picked from its row as the file opens, as the elements list lets it be before anything is drawn.
            val before = allocated()
            session.view.select(selection)
            val pickedWhileOpening = allocated() - before
            val recording = Recording().apply {
                enable(ALLOCATIONS).with("throttle", "100000/s")
                start()
            }
            val firstOpening = spans.size
            val opening = mutableListOf<Long>()
            var quiet = 0
            while (quiet < QUIET_FRAMES) {
                // While the file evaluates, a frame once the engine hands something over, never spun waiting for it.
                if (handed.isEmpty() && session.evaluating) handed.take().invoke()
                opening += frame()
                quiet = if (handed.isEmpty() && session.scene.faces.isNotEmpty()) quiet + 1 else 0
            }
            recording.stop()
            val costliest = spans[firstOpening + opening.indices.maxBy { opening[it] }]
            val sampled = Files.createTempFile("opening", ".jfr").also { recording.dump(it) }.also { recording.close() }
            // Then picked on the model, by a face of it, as the owner clicked it.
            val face = session.scene.faces.firstOrNull { session.view.drawing.partOf(it.body) in parts }
            session.view.select(null)
            frame()
            val beforeClick = allocated()
            face?.let { session.view.select(it) }
            val clicked = allocated() - beforeClick + List(AFTER_FRAMES) { frame() }.sum()
            val counted = Counted(pickedWhileOpening, opening, face != null, clicked, entered(session, parts.first(), allocated, ::frame))
            report.append(reportOf(file.name, "${document.parts.size} parts; $selection, asked for as $name", counted))
            report.appendLine(whereItWent(sampled, costliest, windowIds.toSet()))
            Files.deleteIfExists(sampled)
            File("build/part-click-cost.md").writeText(report.toString())
            println(report)
            assertTrue(pickedWhileOpening <= PICK_BUDGET, "picking it while opening took ${pickedWhileOpening / KB} KB")
            assertTrue(clicked <= PICK_BUDGET, "picking it on the model took ${clicked / KB} KB")
        }
    }

    /** What the window's work came to, in bytes: picked while opening, each frame while opening, and picked on the model. */
    private class Counted(
        val whileOpening: Long,
        val opening: List<Long>,
        val drawn: Boolean,
        val clicked: Long,
        val entered: Pair<Long, Int>,
    )

    /**
     * Part [part] opened from the whole, as a double-click on it opens it: the window's work in bytes over its frames, and
     * how many of the other parts' meshes were moved to stand where they do from it.
     */
    private fun entered(session: Session, part: PartId, allocated: () -> Long, frame: () -> Long): Pair<Long, Int> {
        val (before, moved) = allocated() to session.view.meshesMoved
        // One standing where the view was put moves nothing: one standing elsewhere is opened, as the others move from it.
        val at = session.joined().placements
        val elsewhere = { id: PartId -> at[id] != at[session.seenAs] }
        session.view.enterPart(part.takeIf(elsewhere) ?: session.document.parts.map { it.id }.first(elsewhere))
        val work = allocated() - before + List(AFTER_FRAMES) { frame() }.sum()
        return work to session.view.meshesMoved - moved
    }

    private fun reportOf(file: String, what: String, counted: Counted): String = buildString {
        appendLine("# A part picked while $file opens")
        appendLine()
        appendLine("$what; window work in bytes, counted.")
        appendLine()
        appendLine("- Picked from its row while opening: ${counted.whileOpening / KB} KB")
        val opening = counted.opening
        appendLine("- Frames while opening: ${opening.size}, most in one frame ${opening.max() / KB} KB, all ${opening.sum() / KB} KB")
        val drawn = if (counted.drawn) "" else " (no face of it drawn)"
        appendLine("- Picked on the model once open$drawn: ${counted.clicked / KB} KB with $AFTER_FRAMES frames")
        val (entered, moved) = counted.entered
        appendLine("- Opened from the whole: ${entered / KB} KB with $AFTER_FRAMES frames, $moved meshes of other parts moved")
        appendLine()
    }

    /**
     * What [asked] names, as typed: a part or an assembly whose name is it or begins with it, case and accents aside
     * ("alvaz:1" finds "alváz:1"), a whole name first, then one with or without an instance's number after it, then a
     * beginning, an assembly holding the part of that name before the part; with the parts it holds.
     */
    private fun pickedNamed(document: Document, asked: String): Pair<Selection, Set<PartId>>? {
        val plain = { text: String -> Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim() }
        val wanted = plain(asked)
        val within = { assembly: AssemblyId ->
            document.parts.filter { part ->
                generateSequence(part.assembly) { id -> document.assemblies.firstOrNull { it.id == id }?.parent }.any { it == assembly }
            }.map { it.id }.toSet()
        }
        // A name with an instance's number after it, as "alvaz:1", or without, finds the one of that name either way.
        val bare = { text: String -> plain(text).replace(INSTANCE, "") }
        val ways = listOf<(String) -> Boolean>(
            { plain(it) == wanted },
            { bare(it) == bare(asked) },
            { plain(it).startsWith(wanted) },
        )
        val found = ways.firstNotNullOfOrNull { fits ->
            // An assembly named as the part it holds, as a file's product and its shape often are, is the one asked for.
            val part = document.parts.firstOrNull { fits(it.name) }
            val assembly = document.assemblies.firstOrNull { fits(it.name) && (part == null || part.id in within(it.id)) }
            assembly?.let { Selection.Assembly(it.id) to within(it.id) } ?: part?.let { Selection.Part(it.id) to setOf(it.id) }
        }
        return found
    }

    /**
     * Where the window's work in [span] went, by the samples of what [threads] made that the recording at [file] took:
     * each of our own methods by all made within it, the most first, and each by what it made itself.
     */
    private fun whereItWent(file: Path, span: Pair<Instant, Instant>, threads: Set<Long>): String {
        val within = HashMap<String, Long>()
        val own = HashMap<String, Long>()
        var all = 0L
        val windows = RecordingFile.readAllEvents(file).filter { event ->
            event.eventType.name == ALLOCATIONS && event.thread?.javaThreadId in threads
        }.sortedBy { it.startTime }
        // A thread's first sample weighs all it made since it began, the file read before the recording started included:
        // the test's thread's first weighed a gigabyte, its read, and was shown as the collision search's work (2026-11-19).
        val firsts = windows.distinctBy { it.thread?.javaThreadId }.toSet()
        windows.filter { event ->
            event !in firsts && !event.startTime.isBefore(span.first) && !event.startTime.isAfter(span.second) &&
                // The recording's own setting up, which it does as it is first used, is no work of the window's.
                event.stackTrace?.frames.orEmpty().none { it.method.type.name.startsWith("jdk.jfr.") }
        }.forEach { event ->
            val weight = event.getLong("weight")
            all += weight
            val ours = event.stackTrace?.frames.orEmpty().map {
                "${it.method.type.name.substringAfterLast('.')}.${it.method.name}" to
                    it.method.type.name
            }
                .filter {
                    it.second.startsWith("dittocad.") && !it.second.startsWith(PartClickWhileOpeningTest::class.java.name)
                }.map { it.first }
            ours.distinct().forEach { within.merge(it, weight, Long::plus) }
            ours.firstOrNull()?.let { own.merge(it, weight, Long::plus) }
        }
        return buildString {
            appendLine("## Where the costliest frame's work went, sampled: ${all / KB} KB in all")
            appendLine()
            appendLine("Ours, by all made within each:")
            within.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("- ${it.value / KB} KB ${it.key}") }
            appendLine()
            appendLine("Ours, by what each made itself or in what it called outside ours:")
            own.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("- ${it.value / KB} KB ${it.key}") }
        }
    }

    private fun windowThreads(): List<Long> = Thread.getAllStackTraces().keys.filter {
        it.name.startsWith("AWT-EventQueue")
    }.map { it.threadId() }

    private companion object {
        const val KB = 1000L
        const val ALLOCATIONS = "jdk.ObjectAllocationSample"
        const val SHOWN = 40
        val MARKS = Regex("\\p{M}+")
        val INSTANCE = Regex(":\\d+$")
        const val QUIET_FRAMES = 30
        const val AFTER_FRAMES = 5

        // What one pick may cost the window, all it sets going on that thread included.
        const val PICK_BUDGET = 16_000_000L
    }
}
