package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.exchange.fileText
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.exchange.StepDocuments
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.lang.management.ManagementFactory
import java.text.Normalizer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A part picked while a large file is still opening, then picked on the model once it has: the window's work counted
 * frame by frame, in bytes, never timed. Run only on a file given it, never in the suite
 * (`gradlew :dittocad-ui:jvmTest --tests '*PartClickWhileOpeningTest*' -PassemblyFile=<step> -PclickPart=<part name>`):
 * the owner's RC buggy froze when its part alvaz:1 was clicked soon after it opened (2026-11-19). The evaluation runs on
 * the engine's own thread, as in the app, its results handed to the window between frames. What it found goes to
 * build/part-click-cost.md.
 */
@OptIn(ExperimentalTestApi::class)
class PartClickWhileOpeningTest {
    @Test
    fun aPartPickedWhileALargeFileOpensCostsTheWindowLittle() {
        val path = System.getProperty("dittocad.assemblyFile")
        val name = System.getProperty("dittocad.clickPart")
        assumeTrue(!path.isNullOrBlank() && !name.isNullOrBlank(), "no file or part given")
        val file = File(path)
        val document = StepDocuments.read(fileText(file.readBytes()), file.name).document
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val engine = EngineThread(deliver = { handed.add(it) })
        val report = StringBuilder()
        uiTest {
            // The window's work: the thread the test drives it from, which takes the engine's results, and the AWT thread.
            val window = { listOf(Thread.currentThread().threadId()) + windowThreads() }
            val allocated = { threads.getThreadAllocatedBytes(window().toLongArray()).filter { it > 0 }.sum() }
            val session = Session(document, file.nameWithoutExtension, null, engine)
            session.view.enterPart(null)
            setContent { App(Workspace(session)) }
            // Every part's and assembly's name, written out whole, so the one asked for can be found by its name as the file has it.
            val names = session.document.parts.map { "part ${it.name}" } + session.document.assemblies.map { "assembly ${it.name}" }
            File("build/part-click-names.txt").writeText(names.joinToString("\n"))
            val picked = pickedNamed(session.document, name)
            assumeTrue(
                picked != null,
                "nothing named $name among ${names.size} parts and assemblies of ${file.name}: build/part-click-names.txt",
            )
            val (selection, parts) = checkNotNull(picked)
            fun frame(): Long {
                val before = allocated()
                generateSequence { handed.poll() }.forEach { it() }
                mainClock.advanceTimeByFrame()
                waitForIdle()
                return allocated() - before
            }
            // Picked from its row as the file opens, as the elements list lets it be before anything is drawn.
            val before = allocated()
            session.view.select(selection)
            val pickedWhileOpening = allocated() - before
            val opening = mutableListOf<Long>()
            val start = System.nanoTime()
            var quiet = 0
            while (quiet < QUIET_FRAMES && System.nanoTime() - start < LIMIT_NANOS) {
                opening += frame()
                quiet = if (handed.isEmpty() && session.scene.faces.isNotEmpty()) quiet + 1 else 0
            }
            // Then picked on the model, by a face of it, as the owner clicked it.
            val face = session.scene.faces.firstOrNull { session.view.drawing.partOf(it.body) in parts }
            session.view.select(null)
            frame()
            val beforeClick = allocated()
            face?.let { session.view.select(it) }
            val clicked = allocated() - beforeClick + List(AFTER_FRAMES) { frame() }.sum()
            report.appendLine("# A part picked while ${file.name} opens")
            report.appendLine()
            report.appendLine("${document.parts.size} parts; $selection, asked for as $name; window work in bytes, counted.")
            report.appendLine()
            report.appendLine("- Picked from its row while opening: ${pickedWhileOpening / KB} KB")
            report.appendLine(
                "- Frames while opening: ${opening.size}, most in one frame ${opening.max() / KB} KB, all ${opening.sum() / KB} KB",
            )
            report.appendLine(
                "- Picked on the model once open${if (face == null) " (no face of it drawn)" else ""}: ${clicked / KB} KB with $AFTER_FRAMES frames",
            )
            File("build/part-click-cost.md").writeText(report.toString())
            println(report)
            assertTrue(pickedWhileOpening <= PICK_BUDGET, "picking it while opening took ${pickedWhileOpening / KB} KB")
            assertTrue(clicked <= PICK_BUDGET, "picking it on the model took ${clicked / KB} KB")
        }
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

    private fun windowThreads(): List<Long> = Thread.getAllStackTraces().keys.filter {
        it.name.startsWith("AWT-EventQueue")
    }.map { it.threadId() }

    private companion object {
        const val KB = 1000L
        val MARKS = Regex("\\p{M}+")
        val INSTANCE = Regex(":\\d+$")
        const val QUIET_FRAMES = 30
        const val AFTER_FRAMES = 5
        const val LIMIT_NANOS = 600_000_000_000L

        // What one pick may cost the window, all it sets going on that thread included.
        const val PICK_BUDGET = 16_000_000L
    }
}
