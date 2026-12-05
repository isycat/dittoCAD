package dittocad.bench

import dittocad.kernel.geometry.Tolerance
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlin.system.exitProcess

/**
 * What a run of a face-move corpus came to, against what the corpus says: per refusal class, the drags run, made now,
 * refused where a reference kernel made them (a gap), refused where no reference did, and made with a volume change
 * other than the reference's (a chamfer beside the face kept at its size is the expected difference, counted apart),
 * and made with a volume change other than reference C's, which carries the faces running smoothly into the moved one
 * along with it: counted to be looked into, never failed on.
 * A drag the corpus holds as made and the run refused is lost: the report fails naming each. With `write`, each drag
 * made now that the corpus held as refused is written into the corpus as made, so its list of refusals only shrinks.
 *
 * Args: the corpus, the run's table ([FaceMoveCorpusRun]'s lines, all shares), the report to write, `rep` or `all` as
 * the run was asked, and optionally `write`. A run that made fewer drags than it was asked fails.
 */
fun main(args: Array<String>) {
    val corpus = FaceMoveCorpus(File(args[0]))
    val ran = File(args[1]).readLines().filter { it.isNotBlank() }.map { RunLine.of(it) }.associateBy { it.case }
    val run = CorpusRun(corpus, corpus.cases.mapNotNull { case -> ran[case.index]?.let { case to it } }, args[WHICH_ARG] == ALL)
    val text = run.report()
    File(args[2]).apply { parentFile?.mkdirs() }.writeText(text)
    print(text)
    if (args.getOrNull(WRITE_ARG) == WRITE && run.madeNow.isNotEmpty() && run.sound) {
        corpus.file.writeText(corpus.withMade(run.madeNow.map { it.first.index }.toSet()))
        println("${run.madeNow.size} drags written as made in ${corpus.file}")
    }
    if (!run.sound) {
        println("FACE CORPUS FAILED")
        exitProcess(1)
    }
    println("FACE CORPUS OK")
}

/** The drags of [corpus] a run made, each with its line, against what the corpus holds; [all] where every drag was asked. */
private class CorpusRun(val corpus: FaceMoveCorpus, val runs: List<Pair<FaceMoveCorpus.Case, RunLine>>, all: Boolean) {
    val lost = runs.filter { (case, run) -> case.ours == null && run.result != OK }
    val missing = runs.filter { (_, run) -> run.result == MISSING }
    val madeNow = runs.filter { (case, run) -> case.ours != null && run.result == OK }
    val unmeasured = runs.filter { (_, run) -> run.result == OK && run.why.contains(UNMEASURED) }
    private val asked = corpus.cases.count { all || it.representative }

    /** Nothing lost, nothing missing, and every drag asked came back. */
    val sound: Boolean get() = lost.isEmpty() && missing.isEmpty() && runs.size == asked

    fun report(): String = buildString {
        appendLine("# Face-move corpus: ${corpus.file.name} (${corpus.step}), ${runs.size} drags of ${corpus.cases.size}")
        appendLine()
        corpus.references.forEach { (name, what) -> appendLine("Reference $name: $what.") }
        appendLine()
        appendLine(
            "| Refused as | Drags | Made now | Refused, a reference made it | Refused, no reference made it | " +
                "Made flat, volume unlike A | Made, chamfer kept | Made flat, volume unlike C |",
        )
        appendLine("|---|---|---|---|---|---|---|---|")
        runs.groupBy { (case, _) -> case.ours?.let(corpus.classes::get) ?: "made when last run" }.toList()
            .sortedByDescending { it.second.size }.forEach { (cause, all) -> appendLine(row(cause, all)) }
        appendLine()
        appendLine("Made now that were refused: ${madeNow.size}.")
        appendLine("Lost (made before, refused now): ${lost.size}.")
        appendLine("Made, but the volume of the solid made could not be measured: ${unmeasured.size}.")
        unmeasured.forEach { (case, run) -> appendLine("- UNMEASURED ${case.part} ${case.face} by ${case.by}: ${run.why}") }
        lost.forEach { (case, run) -> appendLine("- LOST ${case.part} ${case.face} by ${case.by}: ${run.result} ${run.why}") }
        missing.forEach { (case, _) -> appendLine("- MISSING ${case.part} ${case.face}: the file has no such part or face") }
        if (runs.size < asked) appendLine("- INCOMPLETE: ${runs.size} drags of the $asked asked came back")
    }

    private fun row(cause: String, all: List<Pair<FaceMoveCorpus.Case, RunLine>>): String {
        val refused = all.filter { it.second.result != OK }
        val gap = refused.count { (case, _) -> case.references.values.any { it.made } }
        val made = all.filter { it.second.result == OK }
        val unlike = made.count { (case, run) -> !run.chamferBeside && differs(case, run) == true }
        val kept = made.count { (case, run) -> run.chamferBeside && differs(case, run) == true }
        val unlikeC = made.count { (case, run) -> differs(case, run, REFERENCE_C) == true }
        return "| $cause | ${all.size} | ${made.size} | $gap | ${refused.size - gap} | $unlike | $kept | $unlikeC |"
    }
}

/**
 * Whether [run]'s volume change differs from [reference]'s for [case]: by more than the run's faces' tolerance allows
 * plus a unit in the last place the reference's volumes are written to. Null where either did not make it or gave no
 * volume, and for a dragged face that is not flat: a drag carries a round face whole where the references offset it, so
 * their solids are not alike. A fillet put on, resized or deleted is the same change in each, so its volume is compared.
 */
private fun differs(case: FaceMoveCorpus.Case, run: RunLine, reference: String = REFERENCE_A): Boolean? {
    if (case.op == FaceMoveCorpus.DRAG && case.surface != FLAT) return null
    val (before, after) = case.references[reference]?.takeIf { it.made }?.volume ?: return null
    val ours = run.volumes ?: return null
    val written = listOf(before, after).maxOf { decimals(it) }
    val allowed = Tolerance.DEFAULT.linear * abs(ours.second) + 10.0.pow(-written)
    return abs((ours.second - ours.first) - (after - before)) > allowed
}

/** The decimals [value] is written to. */
private fun decimals(value: Double): Int = value.toBigDecimal().stripTrailingZeros().scale().coerceAtLeast(0)

/** One line of a corpus run. */
private data class RunLine(
    val case: Int,
    val result: String,
    val why: String,
    val volumes: Pair<Double, Double>?,
    val chamferBeside: Boolean,
) {
    companion object {
        fun of(line: String): RunLine {
            val cells = line.split('\t')
            val volumes = cells[VOLUME_BEFORE].toDoubleOrNull()?.let { before ->
                cells[VOLUME_AFTER].toDoubleOrNull()?.let { before to it }
            }
            return RunLine(cells[0].toInt(), cells[1], cells[WHY], volumes, cells[CHAMFER].toBoolean())
        }
    }
}

private const val OK = "OK"

private const val FLAT = "Plane"

private const val REFERENCE_A = "A"

private const val REFERENCE_C = "C"

private const val WRITE = "write"

private const val WHICH_ARG = 3

private const val WRITE_ARG = 4

private const val WHY = 3

private const val VOLUME_BEFORE = 4

private const val VOLUME_AFTER = 5

private const val CHAMFER = 6
