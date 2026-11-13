package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File

/** How one face was asked how far it goes: the time it took, the bodies built for it, and what was said, none where it was dropped. */
private class Reached(val millis: Double, val built: Long, val said: ClosedFloatingPointRange<Double>?)

/** [ask] of [face] of [body], dropped once it has run [limitSeconds], with its time and the bodies it built. */
private fun reached(
    body: Body,
    face: Face,
    limitSeconds: Long,
    ask: (Body, Face, () -> Boolean) -> ClosedFloatingPointRange<Double>?,
): Reached {
    val start = System.nanoTime()
    val built = MoveWork.built
    val said = ask(body, face) { System.nanoTime() - start < limitSeconds * BILLION }
    return Reached((System.nanoTime() - start) / MILLION, MoveWork.built - built, said)
}

private fun <T : Comparable<T>> List<T>.median(): T = sorted()[size / 2]

/**
 * Every face of the solids of one STEP file that [only] names by their place in the file, from 1, asked how far it
 * goes, as picking it asks: first how far its faces can be made to meet, which a handle shows at once, then its range.
 * For each kind of face, the time and the bodies built for the middle face and for the worst, how many were dropped at
 * [limitSeconds], and how many go no way at all.
 */
internal fun stepReachReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val asks = listOf<Pair<String, (Body, Face, () -> Boolean) -> ClosedFloatingPointRange<Double>?>>(
        "how far its faces meet" to { body, face, going -> Shells.moveHorizon(body, face.name, going = going) },
        "its range" to { body, face, going -> Shells.moveRangeWhile(body, face.name, going = going) },
    )
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { solid ->
            val body = solid.body
            body.faces.groupBy { it.surface::class.simpleName.orEmpty() }.entries.sortedBy { it.key }.flatMap { (kind, faces) ->
                asks.map { (asked, ask) ->
                    val all = faces.map { reached(body, it, limitSeconds, ask) }
                    val still = all.count { it.said?.let { range -> range.start == 0.0 && range.endInclusive == 0.0 } ?: false }
                    val times = "%.1f | %.1f".format(all.map { it.millis }.median(), all.maxOf { it.millis })
                    val bodies = "${all.map { it.built }.median()} | ${all.maxOf { it.built }}"
                    "| ${index + 1} | ${solid.name.replace('|', '/')} | $kind | ${faces.size} | $asked | $times | $bodies | " +
                        "${all.count { it.said == null }} | $still |"
                }
            }.onEach(System.err::println)
        }
    }
    return (
        listOf(
            "| Solid | Name | Kind | Faces | Asked | Middle ms | Worst ms | Middle bodies | Worst bodies | Dropped | Go no way |",
            "|---:|---|---|---:|---|---:|---:|---:|---:|---:|---:|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val MILLION = 1e6
private const val BILLION = 1_000_000_000L
