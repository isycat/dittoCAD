package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.Executors

/** What kind of face [this] is to a move: its surface's kind, and whether a B-spline face of [body] shares an edge with it. */
private fun Face.moveKind(body: Body): String {
    val beside = body.faces.any { other -> other !== this && other.surface is BSplineSurface && other.edges.any { it in edges } }
    return "${surface::class.simpleName}${if (beside) " beside a B-spline face" else ""}"
}

/**
 * How far the normals of [this] face of [body] and of a face round it lie apart at the middle of the edge where they
 * meet most smoothly, with that face's kind: nothing for a face that meets none.
 */
private fun Face.smoothest(body: Body): Pair<Double, String>? = edges.flatMap { edge ->
    body.faces.filter { it !== this && edge in it.edges }.map { other ->
        normalAt(edge.midpoint).distanceTo(other.normalAt(edge.midpoint)) to other.surface::class.simpleName.orEmpty()
    }
}.minByOrNull { it.first }

/** How one move of [face] of [body] by [MOVE] millimetres went. */
private fun moved(body: Body, face: Face): String = when (val made = Shells.moveFace(body, face.name, MOVE)) {
    is Outcome.Done -> "moved"
    is Outcome.Failed -> "refused: ${made.failure.message}"
}

/** How far [face] of [body] goes in and out, as its press-pull asks when the face is picked. */
private fun reach(body: Body, face: Face): String =
    Shells.moveRange(body, face.name).let { "goes from %.6g to %.6g mm".format(it.start, it.endInclusive) }

/**
 * A face of each kind of each solid of one STEP file that has a B-spline face, the one that meets a face round it most
 * smoothly, moved once by [MOVE] millimetres and then asked how far it goes, as picking it asks: each row with how
 * often the solid's B-spline surfaces were evaluated for it, the work whatever else the machine did, and with how far
 * the solid's edges lie off its faces. [only], if not empty, names the solids by their place in the file,
 * from 1, and those are moved whether they have a B-spline face or none. A move or a range that takes longer than
 * [limitSeconds] is named and left running in the background, and goes on counting into the rows after it.
 */
internal fun stepMoveReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.flatMap { (index, entry) ->
        val wanted = { body: Body -> only.isNotEmpty() || body.faces.any { it.surface is BSplineSurface } }
        StepImport.read(entry.key).filter { wanted(it.body) }.flatMap { solid ->
            val body = solid.body
            body.faces.groupBy { it.moveKind(body) }.entries.flatMap { (kind, faces) ->
                val face = faces.minBy { it.smoothest(body)?.first ?: Double.MAX_VALUE }
                val meets = face.smoothest(body)?.let { (apart, other) ->
                    ", normals %.2g apart where it meets a $other most smoothly".format(apart)
                }
                listOf<Pair<String, () -> String>>(
                    "one move" to {
                        moved(body, face)
                    },
                    "its range" to { reach(body, face) },
                ).map { (named, work) ->
                    val start = System.nanoTime()
                    val before = evaluations(body).first
                    val said = bounded(pool, limitSeconds, work)
                    val millis = (System.nanoTime() - start) / MILLION
                    val asked = evaluations(body).first - before
                    val name = "${solid.name.replace('|', '/')}, edges %.2g mm off its faces".format(body.fit)
                    "| ${index + 1} | $name | ${face.name.value.replace(
                        '|',
                        '/',
                    )} | $kind${meets.orEmpty()} | $named | ${"%.0f".format(millis)} | $asked | $said |"
                        .also(System.err::println)
                }
            }
        }
    }
    return (
        listOf(
            "| Solid | Name | Face | Kind | Asked | ms | Evaluations of its B-spline surfaces | Result |",
            "|---:|---|---|---|---|---:|---:|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val MOVE = 0.5
private const val MILLION = 1e6
