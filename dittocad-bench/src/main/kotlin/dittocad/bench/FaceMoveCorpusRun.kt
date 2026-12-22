package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.sourceOf
import dittocad.model.exchange.StepDocuments
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess

/**
 * The cases of a face-move corpus made again, as the app drags a face ([FaceDrag]) or puts on, resizes or deletes a
 * fillet ([FilletOp]): the STEP file opened once, each part
 * evaluated once, each case's face dragged by its distance. One line a case, written as soon as it is made:
 * `case<TAB>result<TAB>ms<TAB>why<TAB>volume before<TAB>volume after<TAB>chamfer beside`. Run by
 * tools/face-move-corpus.sh, which shares the cases among one JVM a core and reads the lines with [FaceMoveCorpusReport].
 *
 * Args: the table to write, the corpus, the STEP file, the share `i/n` (the cases whose place in order is i modulo n),
 * `rep` for the representatives alone or `all`, the milliseconds a drag may take before it is written as over, and
 * optionally the tables of a run that stopped, whose cases are not made again. A case still running long past the
 * limit is written as over and the share exits with status 3, to be started again on the cases left.
 */
fun main(args: Array<String>) {
    val corpus = FaceMoveCorpus(File(args[1]))
    val (mine, of) = args[SHARE_ARG].split('/').map(String::toInt)
    // Cases a stopped run already wrote are not made again: its lines are given, and are joined with these after.
    val done = args.drop(DONE_ARG).flatMap { File(it).readLines() }.mapNotNullTo(HashSet()) { it.substringBefore('\t').toIntOrNull() }
    // Dealt by number, so a share started again with what it wrote given as done keeps its own cases.
    val cases = corpus.cases.filter { (args[WHICH_RUN_ARG] == ALL || it.representative) && it.index !in done && it.index % of == mine }
    val limit = args[LIMIT_ARG]
    val step = File(args[2])
    val opened = StepDocuments.read(fileText(step.readBytes()), step.name)
    forgetLately()
    val evaluator = opened.solids ?: Evaluator()
    val document = opened.document
    val running = Running(document, evaluator, limit.toLong())
    val worker = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
    val patience = maxOf(limit.toLong() * HUNG_LIMITS, HUNG_LEAST_MS)
    File(args[0]).apply { parentFile?.mkdirs() }.printWriter().use { writer ->
        running.sequentially(cases) { case ->
            val made = worker.submit<List<Any>> { running.line(case) }
            val line = try {
                made.get(patience, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                // A case that runs on past its limit without stopping holds its thread for good: it is written as over,
                // and the share ends so that tools/face-move-corpus.sh starts it again on the cases left.
                writer.println(listOf(case.index, "OVER", patience, "$RAN_ON $patience ms", "", "", false).joinToString("\t"))
                writer.flush()
                exitProcess(HUNG_EXIT)
            }
            writer.println(line.joinToString("\t"))
            writer.flush()
        }
    }
    worker.shutdown()
}

/** The case made as its op says, with whether a chamfer rides along beside a dragged face. */
private fun Running.made(case: FaceMoveCorpus.Case, part: Part, base: Evaluation, found: Pair<Body, Face>): Pair<DragOutcome, Boolean> =
    if (case.op == FaceMoveCorpus.DRAG) {
        val drag = FaceDrag(document, part, base, found.first, found.second, case.by)
        drag.outcome(evaluator, limit) to drag.chamferBeside
    } else {
        FilletOp(document, part, base, found.first, found.second, case).outcome(evaluator, limit) to false
    }

/** What every case of a run is made in: the file opened as [document], evaluated by [evaluator], [limit] ms a case. */
internal class Running(val document: Document, val evaluator: Evaluator, val limit: Long) {
    private val byName = document.parts.groupBy { it.name }

    private val bases = HashMap<PartId, Evaluation>()

    private fun source(case: FaceMoveCorpus.Case): Part? = byName[case.part]?.firstOrNull()?.let { document.part(document.sourceOf(it.id)) }

    // Only the single worker can release shared indexes between cases. Parallel lanes rest after joining.
    fun sequentially(cases: List<FaceMoveCorpus.Case>, run: (FaceMoveCorpus.Case) -> Unit) {
        var current: PartId? = null
        cases.forEach { case ->
            val next = source(case)?.id
            if (next != null && next != current) {
                AtRest.comeToRest { }
                current = next
            }
            run(case)
        }
    }

    fun line(case: FaceMoveCorpus.Case): List<Any> = try {
        result(case)
    } finally {
        forgetLately()
    }

    /** A linked instance reads the source's features, so the case edits and evaluates that same source. */
    private fun result(case: FaceMoveCorpus.Case): List<Any> {
        val part = source(case)
        val base = part?.let { bases.getOrPut(it.id) { evaluator.evaluate(document, it.id) } }
        val found = base?.bodies?.values?.asSequence()?.map { it.laidOut() }
            ?.firstNotNullOfOrNull { body -> body.faceNamed(FaceName(case.face))?.let { body to it } }
        return if (part == null || base == null || found == null) {
            listOf(case.index, MISSING, 0, "no part ${case.part} with a face ${case.face}", "", "", false)
        } else {
            lineOf(case, made(case, part, base, found))
        }
    }
}

/** The case's line: what it came to, as [FaceMoveCorpusReport] reads it. */
private fun lineOf(case: FaceMoveCorpus.Case, made: Pair<DragOutcome, Boolean>): List<Any> {
    val (outcome, chamfer) = made
    val why = outcome.why.replace('\t', ' ').replace('\n', ' ')
    return listOf(case.index, outcome.result, outcome.ms, why, outcome.volumes?.first ?: "", outcome.volumes?.second ?: "", chamfer)
}

private const val SHARE_ARG = 3

private const val WHICH_RUN_ARG = 4

private const val LIMIT_ARG = 5

private const val DONE_ARG = 6

internal const val ALL = "all"

/** How many limits a case may run past its own before it is held to run on without stopping. */
internal const val HUNG_LIMITS = 6

/** The least time a case is given before it is held to run on without stopping. */
internal const val HUNG_LEAST_MS = 60_000L

/** The exit status of a share ended by a case that ran on: tools/face-move-corpus.sh starts it again. */
private const val HUNG_EXIT = 3

/** Why a case that ran on past its limit without stopping is over. */
internal const val RAN_ON = "ran on past the limit without stopping, given up after"

internal const val MISSING = "MISSING"
