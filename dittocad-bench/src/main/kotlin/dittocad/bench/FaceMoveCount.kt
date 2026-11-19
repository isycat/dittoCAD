package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File

/**
 * Which faces of STEP files' solids move, each face moved [MOVE] out or in. Each move counted is written as a line
 * `file<TAB>face<TAB>distance<TAB>OK|NO<TAB>why<TAB>milliseconds`, the file by its name without its folder. A move
 * counts as made only where it gives a body and the body's checks find no more than they found in the solid as read: a
 * move that leaves the body worse is no move. Run by tools/face-recount.sh, which shares the moves out among several
 * of these and names every move a change loses.
 *
 * Args: the file to write, then the plan, a file of lines `STEP file<TAB>face<TAB>distance` naming the moves to count,
 * `STEP file<TAB>*<TAB>i/n` for every move of the file whose place in its order is i modulo n, or `STEP file<TAB>rest<TAB>-`
 * for every move of the file that the third arg, the moves planned in all, does not name: a face the counts kept do not
 * know yet. Each STEP file is read once, when its first move is reached.
 */
fun main(args: Array<String>) {
    val plan = File(args[1]).readLines().filter { it.isNotBlank() }.map { it.split('\t') }
    val known = args.getOrNull(2)?.let { all ->
        File(all).readLines().filter { it.isNotBlank() }.map { it.split('\t') }.mapTo(HashSet()) { Triple(it[0], it[1], it[2].toDouble()) }
    }.orEmpty()
    File(args[0]).apply { parentFile?.mkdirs() }.printWriter().use { writer ->
        plan.groupBy({ it[0] }, { it[1] to it[2] }).forEach { (path, asked) ->
            val file = File(path)
            val solids = StepImport.read(fileText(file.readBytes())).map { it.body }
            val moves = solids.flatMap { body -> body.faces.flatMap { face -> listOf(MOVE, -MOVE).map { Move(body, face, it) } } }
            val wanted = asked.filter { it.first != "*" && it.first != REST }.mapTo(HashSet()) { (face, by) -> face to by.toDouble() }
            val shares = asked.filter { it.first == "*" }.map { (_, share) -> share.split('/').map(String::toInt) }
            val rest = asked.any { it.first == REST }
            val counted = moves.filterIndexed { place, move ->
                (move.face.name.value to move.by) in wanted || shares.any { (i, n) -> place % n == i } ||
                    (rest && Triple(path, move.face.name.value, move.by) !in known)
            }
            val found = HashMap<Body, Int>()
            counted.forEach { move ->
                val start = System.nanoTime()
                val how = moved(move, found.getOrPut(move.body) { BodyCheck.findings(move.body).size })
                writer.println("${file.name}\t${move.face.name.value}\t${move.by}\t$how\t${(System.nanoTime() - start) / NANOS_PER_MILLI}")
                writer.flush()
            }
        }
    }
}

/** [face] of [body] moved [by] along its outward normal. */
private class Move(val body: Body, val face: Face, val by: Double)

/** How [move] went: `OK`, or `NO` and why; a body the checks find more in than [found] is refused. */
private fun moved(move: Move, found: Int): String = when (val moved = Shells.moveFace(move.body, move.face.name, move.by)) {
    is Outcome.Done -> BodyCheck.findings(moved.value).size.let { now ->
        if (now <= found) "OK\t" else "NO\tthe moved body's checks find ${now - found} more"
    }
    is Outcome.Failed -> "NO\t" + moved.failure.message.replace('\t', ' ').replace('\n', ' ')
}

/** How far each face is moved each way, in millimetres. */
private const val MOVE = 0.05

private const val NANOS_PER_MILLI = 1_000_000L

/** A plan's line for the moves of a file the moves planned in all do not name. */
private const val REST = "rest"
