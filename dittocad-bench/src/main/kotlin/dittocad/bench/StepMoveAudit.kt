package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import dittocad.numbers.Message
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Which faces an audit moves: flat ones, or cylinders that are not fillets (a fillet's move resizes it, asked elsewhere). */
internal enum class AuditKind { PLANE, CYLINDER }

/**
 * How one face moved one way went: the refusal at each distance tried, from the first, null once one was made; and for the
 * move made, what moving the face back says of it ([backAgain]): null where it gives the body it was moved from.
 */
private class Tried(val solid: String, val face: Face, val sign: Double, val refusals: List<String?>, val back: String? = null)

/**
 * What a move audit asks: every face of [kind] of each solid of the STEP file at [path], moved out and in by the first of
 * [tiers] and, where that is refused, by each shorter one in turn. A move refused at the shortest is a true refusal, one
 * refused only at the longer ones a face that goes less far. [solids] and [faces], if not empty, keep the solids whose
 * path holds one of them and the faces whose name ends in one. Each solid is audited on one of [threads].
 */
internal data class AuditAsk(
    val path: String,
    val kind: AuditKind,
    val tiers: List<Double>,
    val solids: List<String>,
    val faces: List<String>,
    val threads: Int,
) {
    companion object {
        /** The ask from the bench's arguments: the file, the kind, the distances by commas, solids and faces by semicolons, the threads. */
        fun of(args: List<String>) = AuditKind.valueOf(args[1].uppercase()).let { kind ->
            val listed = { at: Int -> args[at].split(';').filter(String::isNotBlank) }
            AuditAsk(args[0], kind, args[2].split(',').map(String::toDouble), listed(3), listed(4), args[5].toInt())
        }
    }
}

/**
 * The audit [ask] names, the file only read:
 * `gradlew :dittocad-bench:stepMoveAudit -Pstep=<file> [-PauditKind=plane|cylinder] [-PauditBy=0.5,0.05,0.005]
 * [-PauditSolids=Boitier/25;Ecrou] [-PauditFaces=.face71] [-PauditThreads=4]`
 */
internal fun stepMoveAuditReport(ask: AuditAsk): String {
    val (path, kind, tiers, solids) = ask
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val wanted = uses.groupBy { it.step }.map { (step, all) ->
        val use = all.first()
        (use.within.map { it.name } + use.name).joinToString("/") to step
    }.filter { (name, _) -> solids.isEmpty() || solids.any(name::contains) }
    val pool = Executors.newFixedThreadPool(ask.threads.coerceAtLeast(1))
    val audited = wanted.map { (name, step) -> pool.submit<List<Tried>> { audit(name, step, kind, tiers, ask.faces) } }
    pool.shutdown()
    pool.awaitTermination(1, TimeUnit.DAYS)
    val tried = audited.flatMap { it.get() }
    return report(kind, tiers, wanted.map { it.first }, tried)
}

private fun audit(name: String, step: String, kind: AuditKind, tiers: List<Double>, faces: List<String>): List<Tried> =
    StepImport.read(step).flatMap { solid ->
        val body = solid.body
        body.faces.filter { face -> moved(body, face, kind) && (faces.isEmpty() || faces.any(face.name.value::endsWith)) }
            .flatMap { face -> listOf(1.0, -1.0).map { sign -> tried(name, body, face, sign, tiers) } }
    }

private fun moved(body: Body, face: Face, kind: AuditKind): Boolean = when (kind) {
    AuditKind.PLANE -> face.surface is Plane
    AuditKind.CYLINDER -> face.surface is Cylinder && Rounds.roundOf(body, face.name, Tolerance.DEFAULT.over(body)) == null
}

/** The refusal of each tier in turn, until one is made, and what moving it back says of the move made. */
private fun tried(solid: String, body: Body, face: Face, sign: Double, tiers: List<Double>): Tried {
    val said = ArrayList<String?>()
    for (by in tiers) {
        val made = guarded { Shells.moveFace(body, face.name, sign * by) }
        said += (made as? Outcome.Failed)?.failure?.message
        if (made is Outcome.Done) return Tried(solid, face, sign, said, backAgain(body, made.value, face, sign * by))
    }
    return Tried(solid, face, sign, said)
}

/**
 * What is wrong with [moved], [body] with [face] moved [by], as moving the face back by as much shows: null where that
 * gives [body] again, its faces named as they were, each corner where one of its own was and as many, and its volume
 * within [VOLUME] of it. A move back refused says nothing of the move: it is said as unchecked.
 */
private fun backAgain(body: Body, moved: Body, face: Face, by: Double): String? {
    val again = when (val back = guarded { Shells.moveFace(moved, face.name, -by) }) {
        is Outcome.Done -> back.value
        is Outcome.Failed -> return "$UNCHECKED: ${back.failure.message}"
    }
    val near = Tolerance.DEFAULT.over(body).linear
    val unmatched = { from: Body, to: Body -> from.vertices.count { v -> to.vertices.none { it.position.distanceTo(v.position) <= near } } }
    val (was, now) = MassProperties.of(body).volume to MassProperties.of(again).volume
    val (had, has) = body.faces.map { it.name.value }.toSet() to again.faces.map { it.name.value }.toSet()
    val wrong = listOfNotNull(
        "faces without ${had - has}, with ${has - had}".takeIf { had != has },
        "${again.vertices.size} corners, not ${body.vertices.size}".takeIf { body.vertices.size != again.vertices.size },
        "${unmatched(body, again)} of its corners not where they were, ${unmatched(again, body)} where none was"
            .takeIf { unmatched(body, again) + unmatched(again, body) > 0 },
        "volume %.9g, not %.9g".format(now, was).takeIf { abs(now - was) > VOLUME * abs(was) },
    )
    return wrong.takeIf { it.isNotEmpty() }?.let { "$WRONG: moved back, ${it.joinToString("; ")}; moved, ${moved.faces.size} faces" }
        ?: "$DRIFTED: %.2g".format((now - was) / was).takeIf { abs(now - was) > DRIFT * abs(was) }
}

/**
 * How far, as a share of it, a body moved there and back may hold a volume other than its own: a file's corners are
 * found again only as near as the file holds them, and its volume drifts with them by a few millionths.
 */
private const val VOLUME = 1e-5

/** A drift of volume there and back that is counted, short of [VOLUME], so that it stays seen. */
private const val DRIFT = 1e-6

/** How a move is said whose body, moved back, is not the one it was moved from. */
private const val WRONG = "WRONG"

/** How a move is said whose body moved back holds a volume more than [DRIFT] and no more than [VOLUME] from its own. */
private const val DRIFTED = "DRIFTED"

/** How a move is said whose move back was refused. */
private const val UNCHECKED = "UNCHECKED"

/** A refusal with the numbers and names of faces in it made alike, so refusals of one kind count together. */
internal fun auditKindOf(said: String): String = said.replace(Regex("""face\d+"""), "face#").replace(Regex("""\d+(\.\d+)?"""), "#")

private fun report(kind: AuditKind, tiers: List<Double>, solids: List<String>, tried: List<Tried>): String = buildString {
    val refusedAt = { t: Tried, tier: Int -> t.refusals.size > tier && t.refusals[tier] != null }
    appendLine("# Move audit: ${kind.name.lowercase()} faces, out and in by ${tiers.joinToString(", then ")} mm")
    appendLine()
    appendLine("${solids.size} solids, ${tried.size} moves.")
    tiers.indices.forEach { tier -> appendLine("Refused at ${tiers[tier]} mm: ${tried.count { refusedAt(it, tier) }}") }
    appendLine()
    appendLine("| Solid | Moves | " + tiers.joinToString(" | ") { "Refused at $it" } + " |")
    appendLine("|---|---:|" + tiers.joinToString("") { "---:|" })
    tried.groupBy {
        it.solid
    }.entries.sortedByDescending { (_, all) -> all.count { refusedAt(it, tiers.lastIndex) } }.forEach { (solid, all) ->
        appendLine(
            "| $solid | ${all.size} | " + tiers.indices.joinToString(" | ") { tier ->
                "${all.count { refusedAt(it, tier) }}"
            } + " |",
        )
    }
    val made = tried.filter { it.refusals.lastOrNull() == null && it.refusals.isNotEmpty() }
    val wrong = made.filter { it.back?.startsWith(WRONG) == true }
    val unchecked = made.filter { it.back?.startsWith(UNCHECKED) == true }
    appendLine()
    val drifted = made.filter { it.back?.startsWith(DRIFTED) == true }
    appendLine(
        "Made: ${made.size}; moved back to the body it was: ${made.size - wrong.size - unchecked.size}" +
            " (its volume between a millionth and ten off in ${drifted.size}); not: ${wrong.size}; move back refused: ${unchecked.size}",
    )
    if (unchecked.isNotEmpty()) {
        appendLine()
        appendLine("## Moves made whose move back was refused, by kind")
        appendLine()
        unchecked.groupingBy { auditKindOf(it.back!!.removePrefix("$UNCHECKED: ")) }.eachCount().entries.sortedByDescending { it.value }
            .forEach { (said, count) -> appendLine("- $count × $said") }
    }
    if (wrong.isNotEmpty()) {
        appendLine()
        appendLine("## Moves made whose body moved back is not the one they were made on")
        appendLine()
        wrong.forEach {
            appendLine(
                "- WRONG '${it.solid}' ${it.face.name.value} ${if (it.sign > 0) "out" else "in"} at ${tiers[it.refusals.lastIndex]}: ${it.back}",
            )
        }
    }
    val last = tried.filter { refusedAt(it, tiers.lastIndex) }
    appendLine()
    appendLine("## Refusals at ${tiers.last()} mm, by kind")
    appendLine()
    last.groupingBy { auditKindOf(it.refusals.last()!!) }.eachCount().entries.sortedByDescending { it.value }.forEach { (said, count) ->
        appendLine("- $count × $said")
    }
    appendLine()
    appendLine("## Every move refused at ${tiers.last()} mm")
    appendLine()
    last.forEach { appendLine("- REFUSED '${it.solid}' ${it.face.name.value} ${if (it.sign > 0) "out" else "in"}: ${it.refusals.last()}") }
}

/**
 * What [move] gives, where the kernel stops on an error of the machine's, as a recursion that runs out of stack, said
 * as a refusal that names it: one move that crashes is counted, and the audit goes on to the rest.
 */
private fun guarded(move: () -> Outcome<Body>): Outcome<Body> = try {
    move()
} catch (crash: StackOverflowError) {
    Outcome.Failed(Failure(FailureKind.INVALID_RESULT, Message.of("$CRASHED: ${crash::class.simpleName}")))
}

/** How a move is said that stopped the kernel with an error of the machine's. */
private const val CRASHED = "the kernel crashed"
