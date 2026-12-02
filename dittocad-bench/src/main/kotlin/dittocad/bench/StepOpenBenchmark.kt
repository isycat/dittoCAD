package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import java.io.File

/** Work that shares nothing, run side by side on the JVM's common pool, as the app runs it. */
private object Together : Tasks {
    override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
}

/** The median, in milliseconds, of [runs] runs of [block] on the clock, after [warmups] runs the JIT compiles on. */
private fun median(runs: Int, warmups: Int, block: () -> Unit): Double {
    repeat(warmups) { block() }
    return List(runs) {
        val start = System.nanoTime()
        block()
        (System.nanoTime() - start) / NANOS_IN_MS
    }.sorted()[runs / 2]
}

/** What each of [found], a file's title with each solid's use and its reading, refused, left out or found, as a report section. */
private fun foundReport(found: List<Triple<String, List<Pair<String, Pair<List<ImportedSolid>, String?>>>, Int>>): String = buildString {
    appendLine("## Refused, left out or found")
    found.forEach { (title, read, failedMeshes) ->
        appendLine()
        appendLine("### $title")
        appendLine()
        val refused = read.mapNotNull { (use, outcome) -> outcome.second?.let { "$use $it" } }
        val findings = read.flatMap { (use, outcome) ->
            outcome.first.flatMap { solid ->
                val shells = solid.body.shells.size
                solid.findings.map {
                    "$use (${solid.body.faces.size} faces, $shells shells)" to
                        "${it.message} at ${it.at} on ${it.faces.take(SHOWN_FACES)}"
                }
            }
        }
        val solids = read.flatMap { it.second.first }
        val split = solids.map { splitCurves(it.body) }.let { all -> all.sumOf { it.first } to all.sumOf { it.second } }
        appendLine(
            "Colours: ${solids.count { it.colour != null }} of ${solids.size} solids coloured, " +
                "${solids.sumOf { it.faceColours.size }} faces coloured. " +
                "Vertices where two edges of one curve meet: ${split.first} between the same faces, ${split.second} between others.",
        )
        appendLine()
        if (refused.isEmpty() && findings.isEmpty() && failedMeshes == 0) appendLine("Nothing refused, left out or found.")
        refused.forEach { appendLine("- $it") }
        if (failedMeshes > 0) appendLine("- $failedMeshes bodies not meshed")
        findings.forEach { (solid, message) -> appendLine("- $solid: ${message.take(SHOWN)}") }
    }
}

/** One solid's own file read whole, or why it was refused. */
private fun readOrWhy(step: String, tasks: Tasks): Pair<List<ImportedSolid>, String?> = try {
    StepImport.read(step, tasks = tasks) to null
} catch (refused: StepException) {
    emptyList<ImportedSolid>() to "refused: ${refused.message}"
} catch (failed: IllegalArgumentException) {
    emptyList<ImportedSolid>() to "failed: ${failed.message}"
}

/**
 * Opening each of [paths] measured stage by stage on the clock, the median of [runs] runs: the parse, the split into
 * solids, every solid read one after another and side by side as the app reads them, and every body meshed within
 * [chord]; then the whole open as the app does it, the document read and each part evaluated and meshed. Then what
 * each reading refused, left out or found, the colours it read, and the curves its file split at a vertex.
 */
internal fun stepOpenReport(paths: List<String>, runs: Int, chord: Double): String = buildString {
    appendLine("# Reading STEP files")
    appendLine()
    appendLine("${Runtime.getRuntime().availableProcessors()} processors; medians of $runs runs on the clock, after $WARMUPS warm-up runs.")
    appendLine()
    appendLine(
        "| File | Parse ms | Split ms | Read one by one ms | Read side by side ms | Meshed side by side ms | Opened ms | Solids | Faces |",
    )
    appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    val found = paths.map { path ->
        val text = fileText(File(path).readBytes())
        val title = File(path).nameWithoutExtension
        // Only the whole open, many times over, for a profile of it alone: -PbenchJvmArgs=-Ddittocad.bench.openedOnly=<runs>.
        System.getProperty(OPENED_ONLY)?.toInt()?.let { times ->
            val opened = median(times, WARMUPS) { opened(text, File(path).name, chord) }
            appendLine("| $title | | | | | | ${"%.0f".format(opened)} | | |")
            return@map Triple(title, emptyList(), 0)
        }
        val parse = median(runs, WARMUPS) { StepFile.parse(text) }
        val file = StepFile.parse(text)
        val split = median(runs, WARMUPS) { StepSplit.of(file, title, Together) }
        val uses = StepSplit.of(file, title, Together).distinctBy { it.step }
        val steps = uses.map { it.step }
        val serial = median(runs, WARMUPS) { steps.forEach { readOrWhy(it, Tasks.ONE_BY_ONE) } }
        val parallel = median(runs, WARMUPS) { Together.all(steps.map { step -> { readOrWhy(step, Together) } }) }
        val read = steps.map { readOrWhy(it, Together) }
        val bodies = read.flatMap { (solids, _) -> solids.map { it.body } }
        val meshed = median(runs, WARMUPS) { Together.all(bodies.map { body -> { Tessellator(chord, tasks = Together).mesh(body) } }) }
        val failedMeshes = Together.all(bodies.map { body -> { Tessellator(chord, tasks = Together).mesh(body) } })
            .count { it is Outcome.Failed }
        val opened = median(runs, WARMUPS) { opened(text, File(path).name, chord) }
        val faces = bodies.sumOf { it.faces.size }
        val cells = listOf(parse, split, serial, parallel, meshed, opened).joinToString(" | ") { "%.0f".format(it) }
        appendLine("| $title | $cells | ${steps.size} | $faces |")
        System.err.println("$title: $cells")
        Triple(title, uses.map { it.name }.zip(read), failedMeshes)
    }
    appendLine()
    append(foundReport(found))
}

/**
 * The vertices of [body] where exactly two edges meet that lie on one curve: those whose edges run between the same
 * faces, then those between different faces, as a hole's rim split where its wall is written in two halves.
 */
private fun splitCurves(body: Body): Pair<Int, Int> {
    val tolerance = Tolerance.DEFAULT
    val facesOf = body.faces.flatMap { face -> face.edges.map { it to face.name } }.groupBy({ it.first }, { it.second })
    val meeting = body.edges.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
        .values.map { it.distinct() }
        .filter { it.size == 2 && it.none(Edge::isClosed) && it[0].curve.coincidesWith(it[1].curve, tolerance) }
    val same = meeting.count { (a, b) -> facesOf[a].orEmpty().toSet() == facesOf[b].orEmpty().toSet() }
    return same to meeting.size - same
}

/**
 * One open of the file [text], named [name], as the app opens it: read and split, its parts' files read and their blends
 * made rows, each part evaluated from the solids that read kept, each body meshed.
 */
private fun opened(text: String, name: String, chord: Double) {
    val read = StepDocuments.read(text, name, tasks = Together)
    val document = read.document
    val evaluator = read.solids ?: Evaluator(tasks = Together)
    val bodies = document.parts.flatMap { evaluator.evaluate(document, it.id).bodies.values }
    val sources = bodies.map { it.motion?.source ?: it }.distinct()
    Together.all(sources.map { body -> { Tessellator(chord, tasks = Together).mesh(body) } })
}

private const val WARMUPS = 2
private const val OPENED_ONLY = "dittocad.bench.openedOnly"
private const val SHOWN_FACES = 4
private const val NANOS_IN_MS = 1e6
private const val SHOWN = 400
