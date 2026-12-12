package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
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
 * move made, what moving the face back says of it ([backAgain]): null where it gives the body it was moved from. Where
 * it failed, [own] is what the check finds of the unmoved solid where it failed: the file's own looseness, which the
 * edit did not make.
 */
private class Tried(
    val solid: String,
    val face: Face,
    val sign: Double,
    val refusals: List<String?>,
    val back: String? = null,
    val own: String? = null,
    val volumes: Pair<Double, Double>? = null,
)

/**
 * What a move audit asks: every face of [kind] of each solid of the STEP file at [path], moved out and in by the first of
 * [tiers] and, where that fails, by each shorter one in turn. A move that fails at the shortest has failed, as has a move
 * made whose move back fails: a real file's solid that cannot be edited is a failure, never a pass. One that fails only
 * at the longer ones is a face that goes less far. [solids] and [faces], if not empty, keep the solids whose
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
        val on = Audited(name, solid.body)
        on.body.faces.filter { face -> moved(on.body, face, kind) && (faces.isEmpty() || faces.any(face.name.value::endsWith)) }
            .flatMap { face -> listOf(1.0, -1.0).map { sign -> tried(on, face, sign, tiers) } }
    }

private fun moved(body: Body, face: Face, kind: AuditKind): Boolean = when (kind) {
    AuditKind.PLANE -> face.surface is Plane
    AuditKind.CYLINDER -> face.surface is Cylinder && Rounds.roundOf(body, face.name, Tolerance.DEFAULT.over(body)) == null
}

/** The solid [name]d whose [body] is audited, and what the check finds of it unmoved, where: the file's own looseness. */
private class Audited(val name: String, val body: Body) {
    val own: List<Finding> by lazy { BodyCheck.findings(body, Tolerance.DEFAULT.over(body)).filter { it.at != null } }
}

/**
 * The failure of each tier in turn, until one is made, and what moving it back says of the move made; for the last
 * failure, the finding of the unmoved solid's own check where it failed ([Audited.own]), if there is one.
 */
private fun tried(on: Audited, face: Face, sign: Double, tiers: List<Double>): Tried {
    val (solid, body) = on.name to on.body
    val said = ArrayList<String?>()
    var failure: Failure? = null
    for (by in tiers) {
        val made = guarded { Shells.moveFace(body, face.name, sign * by) }
        failure = (made as? Outcome.Failed)?.failure
        said += failure?.message
        if (made is Outcome.Done) {
            val back = backAgain(body, made.value, face, sign * by) { failure = it }
            val volumes = MassProperties.of(body).volume to MassProperties.of(made.value).volume
            return Tried(solid, face, sign, said, back, failure?.let { ownAt(it, on.own) }, volumes)
        }
    }
    return Tried(solid, face, sign, said, own = failure?.let { ownAt(it, on.own) })
}

/** What the unmoved solid's check ([own]) finds within [OWN_REACH] of where [failure] stopped, and how far from it. */
private fun ownAt(failure: Failure, own: List<Finding>): String? = own.mapNotNull { finding ->
    failure.at.minOfOrNull { it.distanceTo(finding.at!!) }?.takeIf { it <= OWN_REACH }?.let { it to finding }
}.minByOrNull { it.first }?.let { (off, finding) -> "%s, %.3g mm off".format(finding.message, off) }

/** How near where a move failed the file's own looseness is said as what it failed on. */
private const val OWN_REACH = 1.0

/**
 * What is wrong with [moved], [body] with [face] moved [by], as moving the face back by as much shows: null where that
 * gives [body] again, its faces named as they were, each corner where one of its own was and as many, and its volume
 * within [VOLUME] of it. A corner is where three faces or more meet: where a round face's seam ends is none, and a hole
 * bored again may turn its seam another way. A move back that fails is a failure of its own: it is said as [BACK_FAILED]. A move that
 * closed the face up leaves none to move back: it is said as [CLOSED]. One that took other faces in, as the floor of a
 * blind hole from the far side that the face moved past, leaves them none to come back by: it is said as [TOOK_IN].
 */
private fun backAgain(body: Body, moved: Body, face: Face, by: Double, failed: (Failure) -> Unit): String? {
    if (moved.faceOfName(face.name) == null) return CLOSED
    (body.faces.map { it.name.value }.toSet() - moved.faces.map { it.name.value }.toSet()).takeIf { it.isNotEmpty() }
        ?.let { return "$TOOK_IN: $it" }
    val again = when (val back = guarded { Shells.moveFace(moved, face.name, -by) }) {
        is Outcome.Done -> back.value
        is Outcome.Failed -> return "$BACK_FAILED: ${back.failure.message}".also { failed(back.failure) }
    }
    val near = Tolerance.DEFAULT.over(body).linear
    val (corners, cornersAgain) = cornersOf(body) to cornersOf(again)
    val unmatched = { from: List<Vec3>, to: List<Vec3> -> from.count { v -> to.none { it.distanceTo(v) <= near } } }
    val (was, now) = MassProperties.of(body).volume to MassProperties.of(again).volume
    val (had, has) = body.faces.map { it.name.value }.toSet() to again.faces.map { it.name.value }.toSet()
    val wrong = listOfNotNull(
        "faces without ${had - has}, with ${has - had}".takeIf { had != has },
        "${cornersAgain.size} corners, not ${corners.size}".takeIf { corners.size != cornersAgain.size },
        "${unmatched(corners, cornersAgain)} of its corners not where they were, ${unmatched(cornersAgain, corners)} where none was"
            .takeIf { unmatched(corners, cornersAgain) + unmatched(cornersAgain, corners) > 0 },
        "volume %.9g, not %.9g".format(now, was).takeIf { abs(now - was) > VOLUME * abs(was) },
    )
    return wrong.takeIf { it.isNotEmpty() }?.let { "$WRONG: moved back, ${it.joinToString("; ")}; moved, ${moved.faces.size} faces" }
        ?: "$DRIFTED: %.2g".format((now - was) / was).takeIf { abs(now - was) > DRIFT * abs(was) }
}

/** Where three faces or more of [body] meet. */
private fun cornersOf(body: Body): List<Vec3> =
    body.faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it to face } }
        .groupBy({ it.first }, { it.second }).filterValues { it.size >= CORNER }.keys.map { it.position }

/** How many faces meet at a corner, at the least. */
private const val CORNER = 3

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

/** How a move is said that closed its face up: nothing is left of the face to move back, and nothing failed. */
private const val CLOSED = "CLOSED"

/** How a move is said that took faces besides its own in: they are not there to come back when it is moved back. */
private const val TOOK_IN = "TOOK IN"

/** How a move is said whose move back failed. */
private const val BACK_FAILED = "BACK FAILED"

/** A failure with the numbers and names of faces in it made alike, so failures of one cause count together. */
internal fun auditKindOf(said: String): String = said.replace(Regex("""face\d+"""), "face#").replace(Regex("""\d+(\.\d+)?"""), "#")

private fun report(kind: AuditKind, tiers: List<Double>, solids: List<String>, tried: List<Tried>): String = buildString {
    val failedAt = { t: Tried, tier: Int -> t.refusals.size > tier && t.refusals[tier] != null }
    val made = tried.filter { it.refusals.lastOrNull() == null && it.refusals.isNotEmpty() }
    val failed = tried.filter { failedAt(it, tiers.lastIndex) }
    val backFailed = made.filter { it.back?.startsWith(BACK_FAILED) == true }
    val wrong = made.filter { it.back?.startsWith(WRONG) == true }
    val drifted = made.filter { it.back?.startsWith(DRIFTED) == true }
    val closed = made.filter { it.back == CLOSED }
    val tookIn = made.filter { it.back?.startsWith(TOOK_IN) == true }
    val crashed = failed.count { CRASHED in it.refusals.last()!! } + backFailed.count { CRASHED in it.back!! }
    val own = (failed + backFailed).filter { it.own != null }
    appendLine("# Move audit: ${kind.name.lowercase()} faces, out and in by ${tiers.joinToString(", then ")} mm")
    appendLine()
    appendLine("${solids.size} solids, ${tried.size} moves.")
    appendLine(
        "FAILED: ${failed.size + backFailed.size} (${failed.size} moves at ${tiers.last()} mm, ${backFailed.size} moves back);" +
            " crashed: $crashed",
    )
    appendLine("Failed where the unmoved solid's own check already finds something within $OWN_REACH mm: ${own.size}")
    tiers.indices.forEach { tier -> appendLine("Failed at ${tiers[tier]} mm: ${tried.count { failedAt(it, tier) }}") }
    appendLine()
    appendLine("| Solid | Moves | " + tiers.joinToString(" | ") { "Failed at $it" } + " | Failed back |")
    appendLine("|---|---:|" + tiers.joinToString("") { "---:|" } + "---:|")
    tried.groupBy {
        it.solid
    }.entries.sortedByDescending { (_, all) -> all.count { failedAt(it, tiers.lastIndex) || it in backFailed } }.forEach { (solid, all) ->
        appendLine(
            "| $solid | ${all.size} | " + tiers.indices.joinToString(" | ") { tier ->
                "${all.count { failedAt(it, tier) }}"
            } + " | ${all.count { it in backFailed }} |",
        )
    }
    appendLine()
    appendLine(
        "Made: ${made.size}; moved back to the body it was: ${made.size - wrong.size - backFailed.size - closed.size - tookIn.size}" +
            " (its volume between a millionth and ten off in ${drifted.size}); not: ${wrong.size}; move back failed: ${backFailed.size};" +
            " the face closed up, none left to move back: ${closed.size}; other faces taken in, not there to come back: ${tookIn.size}",
    )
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
    failures(tiers, failed, backFailed)
    volumes(tiers, tried)
}

/**
 * Each move [tried], where its face lies (a point on it as the mean of its corners, and its plane's normal) and, for a
 * move made, the solid's volume before and after, for the moves to be checked apart.
 */
private fun StringBuilder.volumes(tiers: List<Double>, tried: List<Tried>) {
    appendLine()
    appendLine("## Every move, with volumes where made")
    appendLine()
    appendLine("| Solid | Face | Way | By | Volume before | Volume after | Point | Normal |")
    appendLine("|---|---|---|---:|---:|---:|---|---|")
    tried.forEach { t ->
        val corners = t.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
        val point = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.toDouble()
        val normal = (t.face.surface as? Plane)?.frame?.z
        appendLine(
            "| ${t.solid} | ${t.face.name.value} | ${if (t.sign > 0) "out" else "in"} | ${tiers[t.refusals.lastIndex]} | " +
                "%s | %s | %s | %s |".format(
                    t.volumes?.first?.let { "%.9g".format(it) }.orEmpty(),
                    t.volumes?.second?.let { "%.9g".format(it) }.orEmpty(),
                    point.said(),
                    normal?.said(),
                ),
        )
    }
}

private fun Vec3.said() = "%.9g,%.9g,%.9g".format(x, y, z)

/** The [failed] moves and moves back ([backFailed]), by cause and one by one. */
private fun StringBuilder.failures(tiers: List<Double>, failed: List<Tried>, backFailed: List<Tried>) {
    appendLine()
    appendLine("## Failures at ${tiers.last()} mm, by cause")
    appendLine()
    failed.groupingBy { auditKindOf(it.refusals.last()!!) }.eachCount().entries.sortedByDescending { it.value }.forEach { (said, count) ->
        appendLine("- $count × $said")
    }
    if (backFailed.isNotEmpty()) {
        appendLine()
        appendLine("## Moves made whose move back failed, by cause")
        appendLine()
        backFailed.groupingBy { auditKindOf(it.back!!.removePrefix("$BACK_FAILED: ")) }.eachCount().entries.sortedByDescending { it.value }
            .forEach { (said, count) -> appendLine("- $count × $said") }
    }
    appendLine()
    appendLine("## Every failure")
    appendLine()
    val ownSaid = { t: Tried -> t.own?.let { " [the file's own: $it]" }.orEmpty() }
    failed.forEach {
        appendLine("- FAILED '${it.solid}' ${it.face.name.value} ${if (it.sign > 0) "out" else "in"}: ${it.refusals.last()}${ownSaid(it)}")
    }
    backFailed.forEach {
        appendLine(
            "- FAILED BACK '${it.solid}' ${it.face.name.value} ${if (it.sign > 0) "out" else "in"} at ${tiers[it.refusals.lastIndex]}: " +
                it.back!!.removePrefix("$BACK_FAILED: ") + ownSaid(it),
        )
    }
}

/**
 * What [move] gives, where the kernel stops on an error of the machine's, as a recursion that runs out of stack, said
 * as a failure that names it: one move that crashes is counted, and the audit goes on to the rest.
 */
private fun guarded(move: () -> Outcome<Body>): Outcome<Body> = try {
    move()
} catch (crash: StackOverflowError) {
    Outcome.Failed(Failure(FailureKind.INVALID_RESULT, Message.of("$CRASHED: ${crash::class.simpleName}")))
}

/** How a move is said that stopped the kernel with an error of the machine's. */
private const val CRASHED = "the kernel crashed"
