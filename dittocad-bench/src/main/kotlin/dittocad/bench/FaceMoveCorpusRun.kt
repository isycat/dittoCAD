package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.topology.FaceName
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import java.io.File

/**
 * The drags of a face-move corpus made again, as the app drags a face ([FaceDrag]): the STEP file opened once, each part
 * evaluated once, each case's face dragged by its distance. One line a case, written as soon as it is made:
 * `case<TAB>result<TAB>ms<TAB>why<TAB>volume before<TAB>volume after<TAB>chamfer beside`. Run by
 * tools/face-move-corpus.sh, which shares the cases among one JVM a core and reads the lines with [FaceMoveCorpusReport].
 *
 * Args: the table to write, the corpus, the STEP file, the share `i/n` (the cases whose place in order is i modulo n),
 * `rep` for the representatives alone or `all`, and the milliseconds a drag may take before it is written as over.
 */
fun main(args: Array<String>) {
    val corpus = FaceMoveCorpus(File(args[1]))
    val (mine, of) = args[SHARE_ARG].split('/').map(String::toInt)
    val cases = corpus.cases.filter { args[WHICH_RUN_ARG] == ALL || it.representative }.filterIndexed { place, _ -> place % of == mine }
    val limit = args[LIMIT_ARG]
    val step = File(args[2])
    val opened = StepDocuments.read(fileText(step.readBytes()), step.name)
    val evaluator = opened.solids ?: Evaluator()
    val document = opened.document
    val byName = document.parts.groupBy { it.name }
    val bases = HashMap<PartId, Evaluation>()
    File(args[0]).apply { parentFile?.mkdirs() }.printWriter().use { writer ->
        cases.forEach { case ->
            val part = byName[case.part]?.firstOrNull()
            val base = part?.let { bases.getOrPut(it.id) { evaluator.evaluate(document, it.id) } }
            val found = base?.bodies?.values?.asSequence()?.map { it.laidOut() }
                ?.firstNotNullOfOrNull { body -> body.faceNamed(FaceName(case.face))?.let { body to it } }
            val line = if (part == null || base == null || found == null) {
                listOf(case.index, MISSING, 0, "no part ${case.part} with a face ${case.face}", "", "", false)
            } else {
                val drag = FaceDrag(document, part, base, found.first, found.second, case.by)
                val made = drag.outcome(evaluator, limit.toLong())
                listOf(
                    case.index,
                    made.result,
                    made.ms,
                    made.why.replace('\t', ' ').replace('\n', ' '),
                    made.volumes?.first ?: "",
                    made.volumes?.second ?: "",
                    drag.chamferBeside,
                )
            }
            writer.println(line.joinToString("\t"))
            writer.flush()
        }
    }
}

private const val SHARE_ARG = 3

private const val WHICH_RUN_ARG = 4

private const val LIMIT_ARG = 5

internal const val ALL = "all"

internal const val MISSING = "MISSING"
