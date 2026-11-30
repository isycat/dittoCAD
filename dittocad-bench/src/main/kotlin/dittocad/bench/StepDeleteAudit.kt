package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What a face that cannot be deleted alone goes with: how many [faces], null where it goes with none, found in [millis]. */
private class GoesWith(val faces: Int?, val millis: Long)

/**
 * How deleting one face went, in [millis] and [cells], those the searches for where surfaces meet looked at: its
 * [refusal] where it was refused, with where the kernel stopped where it was a [fault] of the kernel's own, else what
 * is [wrong] with the body made, if anything. The cells are one face's own only where the audit runs on one thread.
 */
private class Went(val refusal: String?, val fault: String?, val wrong: String?, val millis: Long, val cells: Long)

/**
 * One [face] of [solid] deleted alone: how that [went], what the face [goes] with where it was refused, the faces
 * [beside] it, and whether it is a [round], a fillet, which comes off with its chain.
 */
private class Deleted(val solid: String, val face: Face, val round: Boolean, val went: Went, val goes: GoesWith, val beside: String) {
    val refusal: String? get() = went.refusal
    val fault: String? get() = went.fault
    val wrong: String? get() = went.wrong
    val millis: Long get() = went.millis
    val cells: Long get() = went.cells
    val whole: Int? get() = goes.faces
    val wholeMillis: Long get() = goes.millis
    val named: String get() = "'$solid' ${face.name.value} (${kindOfSurface(face)})"
}

/**
 * What a delete audit asks: every face of each solid of the STEP file at [path] deleted on its own, as Delete on a
 * picked face does. [solids] and [faces], if not empty, keep the solids whose path holds one of them and the faces
 * whose name ends in one. Each solid is audited on one of [threads].
 */
internal data class DeleteAsk(val path: String, val solids: List<String>, val faces: List<String>, val threads: Int) {
    companion object {
        /** The ask from the bench's arguments: the file, solids and faces by semicolons, the threads. */
        fun of(args: List<String>): DeleteAsk {
            val listed = { at: Int -> args[at].split(';').filter(String::isNotBlank) }
            return DeleteAsk(args[0], listed(1), listed(2), args[3].toInt())
        }
    }
}

/**
 * The audit [ask] names, the file only read:
 * `gradlew :dittocad-bench:stepDeleteAudit -Pstep=<file> [-PauditSolids=Boitier/25;Ecrou] [-PauditFaces=.face71] [-PauditThreads=4]`
 */
internal fun stepDeleteAuditReport(ask: DeleteAsk): String {
    val uses = StepSplit.of(fileText(File(ask.path).readBytes()), File(ask.path).nameWithoutExtension)
    val wanted = uses.groupBy { it.step }.map { (step, all) ->
        val use = all.first()
        (use.within.map { it.name } + use.name).joinToString("/") to step
    }.filter { (name, _) -> ask.solids.isEmpty() || ask.solids.any(name::contains) }
    val pool = Executors.newFixedThreadPool(ask.threads.coerceAtLeast(1))
    val audited = wanted.map { (name, step) -> pool.submit<List<Deleted>> { audit(name, step, ask.faces) } }
    pool.shutdown()
    pool.awaitTermination(1, TimeUnit.DAYS)
    return report(wanted.map { it.first }, audited.flatMap { it.get() })
}

private fun audit(name: String, step: String, faces: List<String>): List<Deleted> = StepImport.read(step).flatMap { solid ->
    val body = solid.body
    val rounds = Rounds.of(body, Tolerance.DEFAULT.over(body)).mapTo(HashSet()) { it.face }
    val was = MassProperties.of(body).volume
    body.faces.filter { face -> faces.isEmpty() || faces.any(face.name.value::endsWith) }.map { face ->
        val (start, cellsBefore) = System.nanoTime() to TracingWork.cells
        val made = Heals.deleteFaces(body, setOf(face.name))
        val cells = TracingWork.cells - cellsBefore
        val millis = (System.nanoTime() - start) / NANOS_IN_MILLI
        val failure = (made as? Outcome.Failed)?.failure
        val refusal = failure?.message
        // A check that stops on a fault of its own says so: the made solid is not known to be whole.
        val wrong = (made as? Outcome.Done)?.let {
            runCatching { wrongWith(body, face, it.value, was) }.getOrElse { e -> "checking it stopped: ${e.message}" }
        }
        val whole = refusal?.let { Heals.wholeOf(body, setOf(face.name)) }
        val goes = GoesWith(whole?.size, (System.nanoTime() - start) / NANOS_IN_MILLI - millis)
        Deleted(name, face, face.name in rounds, Went(refusal, failure?.trace, wrong, millis, cells), goes, beside(body, face))
    }
}

/**
 * What is wrong with [made], [body] less [face]: findings of the check that [body] did not already have, as a file's
 * edges off its faces, the face still there, a face [body] did not have, or a volume that is no number.
 */
private fun wrongWith(body: Body, face: Face, made: Body, volumeWas: Double): String? {
    val was = body.faces.mapTo(HashSet()) { it.name }
    val worked = Tolerance.DEFAULT.over(body)
    // A file's own edge off its own face is measured anew where the edge is longer: the kernel tells those from new ones by where they lie.
    val findings = BodyCheck.findingsSince(made, listOf(body), worked).map { it.message }.distinct()
    val volume = MassProperties.of(made).volume
    return listOfNotNull(
        findings.takeIf { it.isNotEmpty() }?.joinToString("; ", "invalid: "),
        "${face.name.value} is still there".takeIf { made.faceOfName(face.name) != null },
        made.faces.filter { it.origins.none(was::contains) }.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "faces the solid did not have: ") { it.name.value },
        "volume $volume, from $volumeWas".takeIf { !volume.isFinite() || volume <= 0.0 },
    ).takeIf { it.isNotEmpty() }?.joinToString("; ")
}

/**
 * The faces round [face], loop by loop, each with its kind of surface and how the two meet along their edge: at an
 * outside corner (convex), an inside one (concave) or smoothly.
 */
private fun beside(body: Body, face: Face): String = face.loops.joinToString(" | ") { loop ->
    loop.coedges.joinToString(", ") { coedge ->
        val other = body.faces.firstOrNull { it !== face && coedge.edge in it.edges } ?: face
        val at = coedge.edge.midpoint
        val way = if (coedge.forward) 1.0 else -1.0
        val along = coedge.edge.curve.derivative((coedge.edge.start + coedge.edge.end) / 2).normalized() * way
        val rise = (face.normalAt(at) cross along) dot other.normalAt(at)
        val meets = when {
            rise < -SMOOTH -> "convex"
            rise > SMOOTH -> "concave"
            else -> "smooth"
        }
        "${other.name.value.substringAfterLast('.')} ${kindOfSurface(other)} $meets"
    }
}

private fun kindOfSurface(face: Face): String = face.surface::class.simpleName ?: "surface"

private fun report(solids: List<String>, deleted: List<Deleted>): String = buildString {
    val refused = deleted.filter { it.refusal != null }
    val wrong = deleted.filter { it.wrong != null }
    appendLine("# Delete audit: every face deleted on its own")
    appendLine()
    val (made, whole) = deleted.size - refused.size to refused.count { it.whole != null }
    val faults = deleted.count { it.fault != null }
    appendLine("${solids.size} solids, ${deleted.size} faces. Made: $made (wrong: ${wrong.size}).")
    appendLine("Refused: ${refused.size} (faults of the kernel's own: $faults).")
    appendLine("Of those refused, $whole go with the faces round them, ${refused.size - whole} with none.")
    appendLine()
    appendLine("| Kind of face | Faces | Made | Refused |")
    appendLine("|---|---:|---:|---:|")
    deleted.groupBy { (if (it.round) "fillet, " else "") + kindOfSurface(it.face) }.entries.sortedByDescending { it.value.size }
        .forEach { (kind, all) ->
            val refusals = all.count { it.refusal != null }
            appendLine("| $kind | ${all.size} | ${all.size - refusals} | $refusals |")
        }
    appendLine()
    appendLine("| Solid | Faces | Refused |")
    appendLine("|---|---:|---:|")
    deleted.groupBy { it.solid }.entries.sortedByDescending { (_, all) -> all.count { it.refusal != null } }
        .forEach { (solid, all) -> appendLine("| $solid | ${all.size} | ${all.count { it.refusal != null }} |") }
    appendLine()
    appendLine("## Refusals, by kind")
    appendLine()
    refused.groupingBy { auditKindOf(it.refusal!!) }.eachCount().entries.sortedByDescending { it.value }
        .forEach { (said, count) -> appendLine("- $count × $said") }
    appendLine()
    appendLine("## The slowest")
    appendLine()
    deleted.sortedByDescending { it.millis }.take(SLOWEST)
        .forEach { appendLine("- ${it.millis} ms, ${it.cells} cells '${it.solid}' ${it.face.name.value}") }
    appendLine()
    appendLine("## The most cells looked at for where surfaces meet")
    appendLine()
    deleted.sortedByDescending { it.cells }.take(SLOWEST)
        .forEach { appendLine("- ${it.cells} cells, ${it.millis} ms '${it.solid}' ${it.face.name.value}: ${it.refusal ?: "made"}") }
    appendLine()
    appendLine("## The slowest to find what a refused face goes with")
    appendLine()
    refused.sortedByDescending { it.wholeMillis }.take(SLOWEST)
        .forEach { appendLine("- ${it.wholeMillis} ms '${it.solid}' ${it.face.name.value}: ${it.whole ?: "none"}") }
    append(details(deleted))
}

/** Each of [deleted] that needs looking at, a line each: bodies made wrong, faults of the kernel's own, and every refusal. */
private fun details(deleted: List<Deleted>): String = buildString {
    val (wrong, faults) = deleted.filter { it.wrong != null } to deleted.filter { it.fault != null }
    if (wrong.isNotEmpty()) {
        appendLine()
        appendLine("## Deletes made whose body is wrong")
        appendLine()
        wrong.forEach { appendLine("- WRONG ${it.named}: ${it.wrong}. Beside it: ${it.beside}") }
    }
    if (faults.isNotEmpty()) {
        appendLine()
        appendLine("## Deletes the kernel stopped on a fault of its own in")
        appendLine()
        faults.forEach { fault ->
            appendLine("- FAULT ${fault.named}: ${fault.refusal}")
            appendLine("  ${fault.fault?.lines()?.take(FAULT_LINES)?.joinToString(" < ")}")
        }
    }
    appendLine()
    appendLine("## Every delete refused")
    appendLine()
    deleted.filter { it.refusal != null }.forEach {
        val goes = it.whole?.let { size -> "goes with $size faces" } ?: "goes with none"
        appendLine("- REFUSED ${it.named}, $goes: ${it.refusal}. Beside it: ${it.beside}")
    }
}

private const val NANOS_IN_MILLI = 1_000_000L
private const val SLOWEST = 10

/** How many lines of where a fault stopped the report keeps. */
private const val FAULT_LINES = 8

/** The sine of the angle under which two faces are said to meet smoothly along an edge. */
private const val SMOOTH = 1e-6
