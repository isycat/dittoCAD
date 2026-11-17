package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.check.area
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.lang.management.ManagementFactory
import java.util.IdentityHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs

/**
 * What one solid's reading or meshing took: the processor's time on its thread, the [Work] asked of its B-splines, and
 * the edges [asked] most of.
 */
private class Taken(val said: String, val cpuMillis: Double, val work: Work, val asked: List<Asked> = emptyList())

/**
 * A B-spline edge and the evaluations asked of its curve to each of its pieces, with what it is and the faces it lies
 * between, and [whole] the edge and those faces' surfaces as they are, to build again elsewhere.
 */
private class Asked(val perPiece: Double, val said: String, val whole: String)

/** The [SHOWN_EDGES] B-spline edges of [this] solid, named [solid], asked the most evaluations to a piece. */
private fun Body.askedMost(solid: String): List<Asked> = edges.mapNotNull { edge -> (edge.curve as? BSplineCurve)?.let { edge to it } }
    .map { (edge, curve) -> Triple(edge, curve, curve.knots.distinct().size - 1) }
    .sortedByDescending { (_, curve, pieces) -> curve.evaluations.toDouble() / pieces }
    .take(SHOWN_EDGES)
    .map { (edge, curve, pieces) ->
        val on = faces.filter { edge in it.edges }
        val between = on.joinToString(" and ") { "${it.surface::class.simpleName} ${it.name.value}" }
        val kind = "degree ${curve.degree}, rational ${curve.weights != null}"
        Asked(
            curve.evaluations.toDouble() / pieces,
            "| ${solid.replace('|', '/')} | ${curve.evaluations} | $pieces | $kind | $between |",
            "from ${edge.start} to ${edge.end} along $curve" +
                on.joinToString("") { "; on ${it.surface} within ${it.bounds}, forward ${it.forward}" },
        )
    }

/** Evaluations of a solid's B-spline curves and of its B-spline surfaces: the same on every machine, however busy. */
private class Work(val curves: Long, val surfaces: Long) {
    operator fun plus(other: Work) = Work(curves + other.curves, surfaces + other.surfaces)

    operator fun minus(other: Work) = Work(curves - other.curves, surfaces - other.surfaces)

    companion object {
        val NONE = Work(0, 0)
    }
}

/** Each of these once, the same object counted once however many edges or faces lie on it. */
private fun <T> List<T>.once(): Set<T> = IdentityHashMap<T, Unit>().also { seen -> forEach { seen[it] = Unit } }.keys

/** The evaluations asked so far of the B-splines [this] solid lies on. */
private fun Body.work(): Work = Work(
    edges.map { it.curve }.filterIsInstance<BSplineCurve>().once().sumOf { it.evaluations },
    faces.map { it.surface }.filterIsInstance<BSplineSurface>().once().sumOf { it.evaluations },
)

/** [block]'s result with the processor's time this thread spent on it, in milliseconds: time it waited its turn is not counted. */
private fun <T> onProcessor(block: () -> T): Pair<T, Double> = ManagementFactory.getThreadMXBean().let { threads ->
    val start = threads.currentThreadCpuTime
    block() to (threads.currentThreadCpuTime - start) / NANOS
}

/** What a solid's reading or meshing threw, short enough for a cell of the table. */
private fun ExecutionException.why(): String? =
    cause?.let { "${it::class.simpleName}: ${it.message}" }?.take(FINDING_SHOWN)?.replace('|', '/')

/** The cells of the table that say what was [Taken]: empty for a solid still running. */
private fun Taken?.columns(): String = this?.let { "${"%.0f".format(it.cpuMillis)} | ${it.work.curves} | ${it.work.surfaces}" } ?: "| |"

/**
 * Opening one STEP file measured: the parse, the split into solids, and each distinct solid read on its own, with the
 * faces it read, those it left out and why, and the evaluations of its B-splines the reading asked. A solid that takes
 * longer than [limitSeconds] is named and left running alone in the background, so one slow solid never hides the
 * rest; the report says so, since it then shares the processor.
 */
internal fun stepReport(path: String, limitSeconds: Long): String {
    val text = fileText(File(path).readBytes())
    val title = File(path).nameWithoutExtension
    lateinit var file: StepFile
    val parse = once("parse") { file = StepFile.parse(text) }
    lateinit var uses: List<SolidUse>
    val split = once("split") { uses = StepSplit.of(file, title) }
    val solids = uses.groupBy { it.step }
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    var abandoned = 0
    val rows = solids.entries.mapIndexed { index, (step, usesOfIt) ->
        val start = System.nanoTime()
        val read = pool.submit<Taken> {
            val (solids, cpu) = onProcessor { StepImport.read(step) }
            val said = solids.joinToString("; ") { solid ->
                val left = solid.findings.filter { "is not read" in it.message }
                val first = solid.findings.firstOrNull()?.message?.take(FINDING_SHOWN)?.replace('|', '/').orEmpty()
                "${solid.body.faces.size} faces read, ${left.size} left out, checked to ${"%.2g".format(solid.accuracy)} mm, " +
                    "colour ${solid.colour?.hex ?: "none"}, ${solid.faceColours.size} faces coloured, " +
                    "${solid.findings.size} findings $first"
            }
            Taken(
                said,
                cpu,
                solids.fold(Work.NONE) { sum, solid ->
                    sum + solid.body.work()
                },
                solids.flatMap { it.body.askedMost(it.name) },
            )
        }
        val taken = try {
            read.get(limitSeconds, TimeUnit.SECONDS)
        } catch (expected: TimeoutException) {
            abandoned++
            null
        } catch (failed: ExecutionException) {
            Taken("failed: ${failed.why()}", 0.0, Work.NONE)
        }
        val said = taken?.said ?: "over $limitSeconds s, left running"
        val millis = (System.nanoTime() - start) / NANOS
        System.err.println("solid ${index + 1}/${solids.size} ${usesOfIt.first().name}: ${"%.0f".format(millis)} ms, $said")
        "| ${usesOfIt.first().name.replace('|', '/')} | ${usesOfIt.size} | ${"%.0f".format(millis)} | ${taken.columns()} | $said |" to
            taken?.asked.orEmpty()
    }
    return buildString {
        appendLine("# $title")
        appendLine()
        val megabytes = text.length / BYTES_PER_MB
        appendLine("$megabytes MB; parse ${"%.0f".format(parse.medianMillis)} ms; split ${"%.0f".format(split.medianMillis)} ms;")
        val over = if (abandoned > 0) "; $abandoned solids over the limit kept running" else ""
        appendLine("${solids.size} solids, ${uses.size} uses$over.")
        appendLine()
        appendLine("| Solid | Uses | Read ms | Processor ms | Curve evaluations | Surface evaluations | Result |")
        appendLine("|---|---:|---:|---:|---:|---:|---|")
        rows.forEach { appendLine(it.first) }
        appendLine()
        append(askedMost(rows.flatMap { it.second }))
    }
}

/** The table of the B-spline edges among [asked] that were asked the most evaluations to a piece. */
private fun askedMost(asked: List<Asked>): String = (
    listOf(
        "The B-spline edges asked the most evaluations to a piece:",
        "",
        "| Solid | Evaluations | Pieces | Curve | Between |",
        "|---|---:|---:|---|---|",
    ) + asked.sortedByDescending { it.perPiece }.take(SHOWN_EDGES * SHOWN_EDGES).map { it.said } +
        listOf("", "The first of them, whole:", "") + asked.sortedByDescending { it.perPiece }.take(SHOWN_WHOLE).map { it.whole }
    ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())

/** The solids [named] by their places in a file, between commas: none named is all of them. */
private fun solidsNamed(named: String): Set<Int> = named.split(',').mapNotNull(String::toIntOrNull).toSet()

/** The report the arguments ask for of one STEP file, read or meshed solid by solid or opened whole; null where they ask for none. */
internal fun stepReportFor(args: Array<String>): String? = when (args.getOrNull(1)) {
    "step" -> stepReport(args[2], args.getOrNull(3)?.toLong() ?: DEFAULT_STEP_LIMIT)
    "stepMesh" -> {
        val only = args.getOrNull(ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet()
        when (args.getOrNull(ONLY + 1)) {
            "scale" -> stepScaleReport(args[2], args[CHORD].toDouble(), only)
            "faces" -> stepFaceReport(args[2], args[3].toLong(), args[CHORD].toDouble(), only)
            else -> stepMeshReport(args[2], args[3].toLong(), args[CHORD].toDouble(), only)
        }
    }
    "stepAudit" -> stepAuditReport(args[2], args[3].toLong(), args[CHORD].toDouble())
    "stepOpen" -> stepOpenReport(args[2].split(';'), args[3].toInt(), args[CHORD].toDouble())
    "stepDrawing" -> stepDrawingReport(args[2], args[3])
    "stepCut" -> stepCutReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
    )
    "stepMove" -> stepMoveReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
    )
    "stepMoveAudit" -> stepMoveAuditReport(AuditAsk.of(args.drop(2)))
    "stepDeleteAudit" -> stepDeleteAuditReport(DeleteAsk.of(args.drop(2)))
    "stepPull" -> stepPullReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
    )
    "stepRefused" -> stepRefusedReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
        args.getOrNull(CUT_ONLY + 1)?.toDoubleOrNull(),
    )
    "stepReach" -> stepReachReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
    )
    "stepRangeGate" -> stepRangeGateReport(args[2], args[3], args.drop(CUT_ONLY))
    "stepDrag" -> stepDragReport(args[2], args[3].toLong(), solidsNamed(args[CUT_ONLY]), args[CUT_ONLY + 1].toDouble())
    "stepMeet" -> stepMeetReport(args[2], args[3].toLong(), solidsNamed(args.getOrNull(CUT_ONLY).orEmpty()))
    "stepFace" -> stepFaceReport(
        args[2],
        args[3].toLong(),
        args.getOrNull(CUT_ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet(),
        args.getOrNull(CUT_ONLY + 1).orEmpty(),
        args.getOrNull(CUT_ONLY + 2)?.toDoubleOrNull() ?: 0.0,
    )
    // The report named after the solids, as its own task would ask for it and with what else it is asked, with where the kernel
    // was while it was made.
    "stepProfile" -> profiled {
        stepReportFor((args.take(PROFILED) + args.drop(PROFILED + 1)).toTypedArray().also { it[1] = args[PROFILED] }).orEmpty()
    }
    else -> null
}

/**
 * Reading and meshing every distinct solid of one STEP file, three times over in one process: the first pass pays for
 * the code being made ready, the last shows what the work itself costs. Each solid's faces, triangles and times are
 * given for the last pass, to set its cost against its size.
 */
internal fun stepScaleReport(path: String, chord: Double, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val steps = uses.groupBy { it.step }.keys.filterIndexed { index, _ -> only.isEmpty() || index + 1 in only }
    // The thread's own processor time, not the clock's: other work on the machine does not count against it.
    val clock = java.lang.management.ManagementFactory.getThreadMXBean()
    val millis = { from: Long -> (clock.currentThreadCpuTime - from) / NANOS }
    val passes = (1..PASSES).map {
        steps.map { step ->
            val start = clock.currentThreadCpuTime
            val solids = StepImport.read(step)
            val read = millis(start)
            val meshing = clock.currentThreadCpuTime
            val began = System.nanoTime()
            val triangles = solids.sumOf { solid ->
                (Tessellator(chord).mesh(solid.body) as? Outcome.Done)?.value?.faces?.sumOf { it.triangles.size / CORNERS } ?: 0
            }
            listOf(
                solids.sumOf { it.body.faces.size }.toDouble(),
                triangles.toDouble(),
                read,
                millis(meshing),
                (System.nanoTime() - began) / NANOS,
            )
        }
    }
    val totals = passes.mapIndexed { index, pass ->
        "pass ${index + 1}: read ${"%.0f".format(pass.sumOf { it[2] })} ms, mesh ${"%.0f".format(pass.sumOf { it[3] })} ms " +
            "of this thread's processor, ${"%.0f".format(pass.sumOf { it[WALL] })} ms by the clock"
    }
    val rows = passes.last().mapIndexed { index, solid ->
        val (faces, triangles, read) = solid
        val mesh = solid[WALL]
        "| ${index + 1} | ${faces.toInt()} | ${triangles.toInt()} | ${"%.1f".format(read)} | ${"%.1f".format(mesh)} | " +
            "${"%.0f".format(read * MICROS / faces)} | ${"%.0f".format(mesh * MICROS / maxOf(triangles, 1.0))} |"
    }
    val head =
        listOf(
            "| Solid | Faces | Triangles | Read ms | Mesh ms by the clock | Read us/face | Mesh us/triangle |",
            "|---:|---:|---:|---:|---:|---:|---:|",
        )
    return (totals + "" + head + rows).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val PASSES = 3
private const val WALL = 4
private const val MICROS = 1000.0
private const val DEFAULT_STEP_LIMIT = 120L
private const val PROFILED = 5
private const val CHORD = 4
private const val ONLY = 5
private const val CUT_ONLY = 4

/**
 * Meshing each distinct solid of one STEP file measured, within [chord] millimetres: the triangles it took and the
 * evaluations of its B-splines, or why it failed. [only], if not empty, names the solids to mesh by their place in the file, from 1. A solid that takes longer
 * than [limitSeconds] is named and left running in the background.
 */
internal fun stepMeshReport(path: String, limitSeconds: Long, chord: Double, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.map { (index, entry) ->
        val solids = StepImport.read(entry.key)
        val start = System.nanoTime()
        val meshed = pool.submit<Taken> {
            val before = solids.fold(Work.NONE) { sum, solid -> sum + solid.body.work() }
            val (said, cpu) = onProcessor {
                solids.joinToString("; ") { solid ->
                    when (val mesh = Tessellator(chord).mesh(solid.body)) {
                        is Outcome.Done -> "${solid.body.faces.size} faces, ${mesh.value.faces.sumOf {
                            it.triangles.size / CORNERS
                        }} triangles"
                        is Outcome.Failed -> "failed: ${mesh.failure.message}"
                    }
                }
            }
            Taken(said, cpu, solids.fold(Work.NONE) { sum, solid -> sum + solid.body.work() } - before)
        }
        val taken = try {
            meshed.get(limitSeconds, TimeUnit.SECONDS)
        } catch (expected: TimeoutException) {
            null
        } catch (failed: ExecutionException) {
            Taken("threw ${failed.why()}", 0.0, Work.NONE)
        }
        val said = (taken?.said ?: "over $limitSeconds s, left running").replace('|', '/')
        val millis = (System.nanoTime() - start) / NANOS
        val row = "| ${index + 1} | ${entry.value.first().name.replace('|', '/')} | ${"%.0f".format(millis)} | ${taken.columns()} | $said |"
        row.also(System.err::println)
    }
    return (
        listOf(
            "| Solid | Name | Mesh ms | Processor ms | Curve evaluations | Surface evaluations | Result |",
            "|---:|---|---:|---:|---:|---:|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

/** Each face of the solids [only] meshed alone, those that fail, are slow or take many triangles described. */
internal fun stepFaceReport(path: String, limitSeconds: Long, chord: Double, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { it.body.faces }.mapNotNull { face ->
            val start = System.nanoTime()
            val meshed = pool.submit<Pair<Int, String>> {
                when (val mesh = Tessellator(chord).mesh(Body(listOf(face)))) {
                    is Outcome.Done -> mesh.value.faces.sumOf { it.triangles.size / CORNERS }.let { it to "$it triangles" }
                    is Outcome.Failed -> -1 to "failed: ${mesh.failure.message}"
                }
            }
            val (count, said) = try {
                meshed.get(limitSeconds, TimeUnit.SECONDS)
            } catch (expected: TimeoutException) {
                -1 to "over $limitSeconds s, left running"
            } catch (failed: ExecutionException) {
                -1 to "threw ${failed.cause?.let { "${it::class.simpleName}: ${it.message}" }?.take(FINDING_SHOWN)}"
            }
            val millis = (System.nanoTime() - start) / NANOS
            if (count in 0..MANY_TRIANGLES && millis < SLOW_FACE) return@mapNotNull null
            val row = "| ${index + 1} | ${face.name} | ${"%.0f".format(millis)} | $said | ${described(face)} |"
            row.also(System.err::println)
        }
    }
    return rows.joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

/**
 * Each face of every solid of one STEP file meshed within [chord] millimetres, its mesh's area set beside the area its
 * boundary encloses on its surface: a face whose mesh covers what its loops cut away, or leaves out what they keep, or
 * that fails, is listed. The mesh's chords lie inside a curved surface, so a little less area is no fault.
 */
internal fun stepAuditReport(path: String, limitSeconds: Long, chord: Double): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val solids = uses.groupBy { it.step }.entries.withIndex().toList()
    var faces = 0
    val rows = solids.flatMap { (index, entry) ->
        val audited = pool.submit<Pair<Int, List<String>>> {
            val read = StepImport.read(entry.key).flatMap { it.body.faces }
            read.size to read.mapNotNull { face -> audited(index + 1, face, chord) }
        }
        try {
            audited.get(limitSeconds, TimeUnit.SECONDS).let { (count, listed) -> listed.also { faces += count } }
        } catch (expected: TimeoutException) {
            listOf("| ${index + 1} | | | | over $limitSeconds s, left running |")
        } catch (failed: ExecutionException) {
            listOf("| ${index + 1} | | | | threw ${failed.why()} |")
        }.onEach(System.err::println)
    }
    return (
        listOf(
            "${File(
                path,
            ).name}: ${solids.size} solids, $faces faces read, ${rows.size} listed (mesh area off by more than its chords allow, or failed)",
            "",
            "| Solid | Face | Exact area | Mesh area | Face |",
            "|---:|---|---:|---:|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

/** The row for [face] meshed alone within [chord], where its mesh fails or covers other than what its loops enclose. */
private fun audited(solid: Int, face: Face, chord: Double): String? {
    val said = { exact: String, meshed: String, why: String ->
        "| $solid | ${face.name} | $exact | $meshed | ${why.replace('|', '/').take(FINDING_SHOWN)}; ${described(face)} |"
    }
    val exact = runCatching { face.area() }
    val mesh = runCatching { Tessellator(chord).mesh(Body(listOf(face))) }
    return when (val done = mesh.getOrNull()) {
        null -> said(exact.text(), "", "threw ${mesh.exceptionOrNull()}")
        is Outcome.Failed -> said(exact.text(), "", "failed: ${done.failure.message}")
        is Outcome.Done -> {
            val meshed = meshArea(done.value.faces.single())
            val rim = done.value.edges.sumOf { line -> line.points.zipWithNext { a, b -> a.distanceTo(b) }.sum() }
            val area = exact.getOrNull()
            // A chord cuts off at most its sag times its length. Flat pieces lie inside a curved surface and cover less
            // of it, by a share its bend sets: a mesh that covers more than its loops allow, or far less, is wrong.
            val slack = rim * chord
            if (area != null && meshed - area <= slack + area * AREA_SHARE &&
                area - meshed <= slack + area * SAG_SHARE
            ) {
                null
            } else {
                said(exact.text(), "%.4g".format(meshed), "")
            }
        }
    }
}

private fun Result<Double>.text(): String = fold({ "%.4g".format(it) }, { "threw ${it::class.simpleName}" })

private fun meshArea(mesh: dittocad.kernel.mesh.FaceMesh): Double = (mesh.triangles.indices step CORNERS).sumOf { i ->
    val (a, b, c) = Triple(mesh.positions[mesh.triangles[i]], mesh.positions[mesh.triangles[i + 1]], mesh.positions[mesh.triangles[i + 2]])
    ((b - a) cross (c - a)).length / 2.0
}

private fun described(face: Face): String {
    val surface = face.surface
    val own = if (surface is BSplineSurface) {
        "B-spline ${surface.degreeU}x${surface.degreeV}, net ${surface.net.size}x${surface.net.first().size}, " +
            "knotsU ${surface.knotsU.distinct().size} knotsV ${surface.knotsV.distinct().size}, rational ${surface.weights != null}, " +
            "period ${surface.periodU}, spanU ${surface.spanU}, spanV ${surface.spanV}"
    } else {
        surface.toString().take(FINDING_SHOWN)
    }
    val edges = face.loops.joinToString(" / ") { loop -> loop.coedges.joinToString(",") { it.edge.curve::class.simpleName.orEmpty() } }
    return "$own; box ${face.bounds.size}; loops: $edges"
}

private const val SHOWN_EDGES = 4
private const val SHOWN_WHOLE = 6
private const val MANY_TRIANGLES = 5000
private const val SLOW_FACE = 300.0
private const val CORNERS = 3
private const val NANOS = 1e6
private const val BYTES_PER_MB = 1_000_000
private const val FINDING_SHOWN = 200
private const val AREA_SHARE = 0.002
private const val SAG_SHARE = 0.05
