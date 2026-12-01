package dittocad.ui

import dittocad.exchange.fileText
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.F3dDocuments
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * What editing a real assembly costs, counted and timed: run only on a file the owner gave, never in the suite
 * (`gradlew :dittocad-ui:jvmTest --tests '*AssemblyFileCostTest*' -PassemblyFile=<file>`). Each step's parts
 * evaluated anew, bodies meshed and files read, and how long it took, go to build/assembly-cost.md beside the test's
 * output. The owner's priority is performance: Wabeco and the RC buggy are the files this is for.
 */
class AssemblyFileCostTest {
    private class Cost(val what: String, val parts: Int, val meshed: Int, val read: Int, val took: Duration)

    @Test
    fun countWhatEditingTheGivenAssemblyCosts() {
        val path = System.getProperty("dittocad.assemblyFile")
        assumeTrue(!path.isNullOrBlank(), "no file given")
        val file = File(path)
        val costs = mutableListOf<Cost>()
        lateinit var session: Session
        fun step(what: String, work: () -> Unit) {
            val before = if (costs.isEmpty()) Triple(0, 0, 0) else Triple(session.partsEvaluated, session.bodiesMeshed, session.filesRead)
            val start = TimeSource.Monotonic.markNow()
            work()
            session.view.drawing
            val took = start.elapsedNow()
            costs +=
                Cost(
                    what,
                    session.partsEvaluated - before.first,
                    session.bodiesMeshed - before.second,
                    session.filesRead - before.third,
                    took,
                )
        }
        step("open") {
            // A STEP file's solids read with it are handed to the session, as the app hands them: none read again.
            val opened = openedOf(file)
            session = Session(opened.document, file.nameWithoutExtension, read = opened.solids).also { it.view.enterPart(null) }
        }
        val parts = session.document.parts
        val own = parts.filter { it.link == null }
        step("rename a part") { session.changeDocument(session.document.updatingPart(own.last().id) { it.copy(name = it.name + " 2") }) }
        val moving = parts.last().id
        repeat(DRAG_STEPS) { index ->
            step("drag step ${index + 1}: ${parts.last().name} moved 1 mm") {
                val at = Transform.translation(Vec3(index + 1.0, 0.0, 0.0)) after Joining.placementOf(session.document, moving)
                val placed = session.document.copy(
                    places =
                    session.document.places.filterNot { it.part == moving } + Joining.placeOf(moving, at),
                )
                session.changeDocument(placed)
            }
        }
        step("undo") { session.undo() }
        if (parts.size >
            2
        ) {
            step("remove a part from the middle") { session.changeDocument(session.document.removingPart(parts[parts.size / 2].id)) }
        }
        val report = buildString {
            appendLine("# What editing ${file.name} costs")
            appendLine()
            appendLine(
                "${parts.size} parts (${own.size} made, ${parts.size - own.size} instances), ${session.document.assemblies.size} assemblies, ${session.document.joints.size} joints.",
            )
            appendLine()
            appendLine("| Step | Parts evaluated | Bodies meshed | Files read | Took |")
            appendLine("|---|---|---|---|---|")
            costs.forEach { appendLine("| ${it.what} | ${it.parts} | ${it.meshed} | ${it.read} | ${it.took.inWholeMilliseconds} ms |") }
        }
        File("build/assembly-cost.md").writeText(report)
        println(report)
    }

    private fun openedOf(file: File): OpenedStep = when (file.extension.lowercase()) {
        "step", "stp" -> StepDocuments.read(fileText(file.readBytes()), file.name)
        "f3d" -> OpenedStep(F3dDocuments.read(file.readBytes(), file.name).document)
        else -> OpenedStep(DocumentFormat.decode(file.readText()))
    }

    private companion object {
        const val DRAG_STEPS = 5
    }
}
