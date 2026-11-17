package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.topology.FaceName
import java.io.File
import java.lang.management.ManagementFactory

/**
 * How far each face of [asked] of the solid named [solid] of one STEP file goes, as picking it asks, with the cells its
 * search looked at and the megabytes it left behind for the collector: each of [asked] is a face's name, `=`, the most
 * cells its range may take and, after another `=` where it is given, the most megabytes. A range that took more fails
 * the run, so work that has grown back is seen before it is pushed.
 */
internal fun stepRangeGateReport(path: String, solid: String, asked: List<String>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val body = uses.groupBy { it.step }.keys.flatMap { StepImport.read(it) }.first { it.name == solid }.body
    val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val rows = asked.map { it.split('=') }.map { parts ->
        val (cells, bytes) = TracingWork.cells to bean.getThreadAllocatedBytes(Thread.currentThread().id)
        val range = Shells.moveRange(body, FaceName(parts[0]))
        val megabytes = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / BYTES_IN_MEGABYTE
        val said = "%.6g to %.6g mm".format(range.start, range.endInclusive)
        Ranged(parts[0], said, TracingWork.cells - cells, parts[1].toLong(), megabytes, parts.getOrNull(2)?.toLong())
    }
    val over = rows.filter { it.cells > it.mostCells }.map { "${it.face} (${it.cells} of ${it.mostCells} cells)" } +
        rows.filter { it.megabytes > (it.mostMegabytes ?: Long.MAX_VALUE) }.map { "${it.face} (${it.megabytes} of ${it.mostMegabytes} MB)" }
    check(over.isEmpty()) { "More work than allowed: ${over.joinToString()}" }
    return (
        listOf("| Face | Range | Cells | Most cells | MB | Most MB |", "|---|---|---:|---:|---:|---:|") +
            rows.map { "| ${it.face} | ${it.range} | ${it.cells} | ${it.mostCells} | ${it.megabytes} | ${it.mostMegabytes ?: ""} |" }
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

/** A face's range as found: what it is, and the cells its search looked at and the megabytes it left behind, each beside the most allowed. */
private class Ranged(
    val face: String,
    val range: String,
    val cells: Long,
    val mostCells: Long,
    val megabytes: Long,
    val mostMegabytes: Long?,
)

private const val BYTES_IN_MEGABYTE = 1_000_000L
