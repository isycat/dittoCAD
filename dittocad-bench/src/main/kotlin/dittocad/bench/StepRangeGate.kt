package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.topology.FaceName
import java.io.File

/**
 * How far each face of [asked] of the solid named [solid] of one STEP file goes, as picking it asks, with the cells its
 * search looked at: each of [asked] is a face's name, `=`, and the most cells its range may take. A range that took
 * more fails the run, so work that has grown back is seen before it is pushed.
 */
internal fun stepRangeGateReport(path: String, solid: String, asked: List<String>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val body = uses.groupBy { it.step }.keys.flatMap { StepImport.read(it) }.first { it.name == solid }.body
    val rows = asked.map { it.substringBefore('=') to it.substringAfter('=').toLong() }.map { (face, most) ->
        val before = TracingWork.cells
        val range = Shells.moveRange(body, FaceName(face))
        Triple(face, TracingWork.cells - before, most) to "%.6g to %.6g mm".format(range.start, range.endInclusive)
    }
    val over = rows.map { it.first }.filter { (_, cells, most) -> cells > most }
    check(over.isEmpty()) { "More cells than allowed: ${over.joinToString { (face, cells, most) -> "$face ($cells of $most)" }}" }
    return (
        listOf("| Face | Range | Cells | Most cells |", "|---|---|---:|---:|") +
            rows.map { (counted, range) -> "| ${counted.first} | $range | ${counted.second} | ${counted.third} |" }
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}
