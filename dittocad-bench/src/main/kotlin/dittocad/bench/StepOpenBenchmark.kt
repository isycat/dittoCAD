package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import java.io.File

/** Work that shares nothing, run side by side on the JVM's common pool, as the app runs it. */
private object SideBySide : Tasks {
    override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
}

/** What one opening of a file took on the clock, stage by stage, in milliseconds, and what it made. */
private class Opening(val how: String, val read: Double, val evaluated: Double, val meshed: Double, val made: String)

/**
 * One opening of the STEP file [text], named [file], as the app opens it: the document read and split into its solids'
 * own files, each part evaluated, and every body that is not another moved meshed within [chord], the pieces of each
 * stage run by [tasks].
 */
private fun opening(how: String, text: String, file: String, chord: Double, tasks: Tasks): Opening {
    lateinit var document: Document
    val read = once("read") { document = StepDocuments.read(text, file, tasks = tasks).document }
    val evaluator = Evaluator(tasks = tasks)
    lateinit var bodies: List<Body>
    val evaluated = once("evaluate") { bodies = document.parts.flatMap { evaluator.evaluate(document, it.id).bodies.values } }
    val sources = bodies.map { it.motion?.source ?: it }.distinct()
    lateinit var meshes: List<Outcome<BodyMesh>>
    val meshed = once("mesh") { meshes = tasks.all(sources.map { body -> { Tessellator(chord, tasks = tasks).mesh(body) } }) }
    val triangles = meshes.sumOf { mesh -> (mesh as? Outcome.Done)?.value?.faces?.sumOf { it.triangles.size / CORNERS_EACH } ?: 0 }
    val made = "${bodies.size} bodies, ${sources.size} meshed, ${meshes.count { it is Outcome.Failed }} refused, " +
        "$triangles triangles, ${evaluator.filesRead} files read"
    return Opening(how, read.medianMillis, evaluated.medianMillis, meshed.medianMillis, made)
}

/**
 * Opening one STEP file measured whole, as the app opens it, three times in one process: side by side before anything
 * of it is compiled, as the first file opened after the app starts; then one after another; then side by side again.
 * Times are the clock's, so they are this machine's as busy as it was.
 */
internal fun stepOpenReport(path: String, chord: Double): String {
    val text = fileText(File(path).readBytes())
    val runs = listOf(
        "side by side, first in the process" to SideBySide,
        "one after another" to Tasks.ONE_BY_ONE,
        "side by side" to SideBySide,
    )
        .map { (how, tasks) -> opening(how, text, File(path).name, chord, tasks) }
    return buildString {
        appendLine("# ${File(path).nameWithoutExtension}")
        appendLine()
        appendLine("${Runtime.getRuntime().availableProcessors()} processors.")
        appendLine()
        appendLine("| Opened | Read and split ms | Evaluated ms | Meshed ms | All ms | Made |")
        appendLine("|---|---:|---:|---:|---:|---|")
        runs.forEach {
            val cells = listOf(it.read, it.evaluated, it.meshed, it.read + it.evaluated + it.meshed).joinToString(" | ") { ms ->
                "%.0f".format(ms)
            }
            appendLine("| ${it.how} | $cells | ${it.made} |")
        }
    }
}

private const val CORNERS_EACH = 3
