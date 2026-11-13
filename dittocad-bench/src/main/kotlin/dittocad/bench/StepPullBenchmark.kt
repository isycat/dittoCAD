package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.Executors

/**
 * How a pull of [face] of [body] by [by] millimetres went: nothing where it moved, and where it did not, what was said
 * and the kinds of the faces it was said of.
 */
private fun refusal(body: Body, face: Face, by: Double): String? =
    (Shells.moveFace(body, face.name, by) as? Outcome.Failed)?.failure?.let { failure ->
        val kinds = failure.faces.mapNotNull { name -> body.faces.firstOrNull { it.name == name }?.surface?.let { it::class.simpleName } }
        failure.message + if (kinds.isEmpty()) "" else ", said of ${kinds.sorted().joinToString(", ")}"
    }

/**
 * Every flat face of the solids of one STEP file that [only] names by their place in the file, from 1, pulled out and
 * pushed in by [PULL] millimetres, as a drag of its handle first asks: how many go each way, and what the others say,
 * each saying counted and with the first face that said it. A pull that takes longer than [limitSeconds] is counted
 * as that and left running in the background.
 */
internal fun stepPullReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { solid ->
            val body = solid.body
            val flat = body.faces.filter { it.surface is Plane }
            listOf(PULL, -PULL).flatMap { by ->
                val start = System.nanoTime()
                val said = flat.map { face -> face to bounded(pool, limitSeconds) { refusal(body, face, by) } }
                val millis = (System.nanoTime() - start) / MILLION
                val row = { count: Int, ms: String, result: String ->
                    "| ${index + 1} | ${solid.name.replace('|', '/')} | $by | $count of ${flat.size} | $ms | $result |"
                }
                listOf(row(said.count { it.second == null }, "%.0f".format(millis), "moved")) +
                    said.filter { it.second != null }.groupBy { it.second.orEmpty() }.entries
                        .sortedByDescending { it.value.size }
                        .map { (why, faces) -> row(faces.size, "", "$why, first ${faces.first().first.name.value.replace('|', '/')}") }
            }.onEach(System.err::println)
        }
    }
    return (
        listOf(
            "| Solid | Name | Pulled by, mm | Flat faces | ms for all | Result |",
            "|---:|---|---:|---:|---:|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val PULL = 0.5
private const val MILLION = 1e6
