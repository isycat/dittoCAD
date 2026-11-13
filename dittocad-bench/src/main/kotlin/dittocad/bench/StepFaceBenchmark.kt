package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.Executors

/** One move of [face] of [body] by [by]: the time it took, the moves begun and the bodies built for it, and what it said. */
private fun moved(body: Body, face: Face, by: Double): String {
    val (begun, built) = MoveWork.begun to MoveWork.built
    val start = System.nanoTime()
    val said = (Shells.moveFace(body, face.name, by) as? Outcome.Failed)?.failure?.message ?: "goes"
    return "${"%.1f".format((System.nanoTime() - start) / MILLION)} | ${MoveWork.begun - begun} | ${MoveWork.built - built} | $said"
}

/**
 * The faces named [named], in full or by the last part of their name, of the solids of one STEP file that [only] names
 * by their place in the file, from 1, each moved [by] millimetres [TIMES] times over: what each move took, the moves
 * begun and the bodies built for it, and what it said. Names, numbers and messages only. A move that takes longer than
 * [limitSeconds] is said to, and left running.
 */
internal fun stepFaceReport(path: String, limitSeconds: Long, only: Set<Int>, named: String, by: Double): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { solid ->
            solid.body.faces.filter { named in listOf(it.name.value, it.name.value.substringAfterLast('.')) }.flatMap { face ->
                (1..TIMES).map { time ->
                    val went = bounded(pool, limitSeconds) { moved(solid.body, face, by) }
                    "| ${index + 1} | ${face.name.value.replace('|', '/')} | $by | $time | $went |"
                }
            }.onEach(System.err::println)
        }
    }
    return (
        listOf("| Solid | Face | By mm | Move | ms | Moves begun | Bodies built | Said |", "|---:|---|---:|---:|---:|---:|---:|---|") + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

// How many times over a face is moved, the first with nothing of the body worked out yet.
private const val TIMES = 5
private const val MILLION = 1e6
