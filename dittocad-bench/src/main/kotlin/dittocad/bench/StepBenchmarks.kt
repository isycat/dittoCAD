package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Opening one STEP file timed: the parse, the split into solids, and each distinct solid read on its own, with the faces
 * it read, those it left out and why. A solid that takes longer than [limitSeconds] is named and left running alone in
 * the background, so one slow solid never hides the rest; the report says so, since it then shares the processor.
 */
internal fun stepReport(path: String, limitSeconds: Long): String {
    val text = fileText(File(path).readBytes())
    val title = File(path).nameWithoutExtension
    val parse = once("parse") { StepFile.parse(text) }
    lateinit var uses: List<SolidUse>
    val split = once("split") { uses = StepSplit.of(text, title) }
    val solids = uses.groupBy { it.step }
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    var abandoned = 0
    val rows = solids.entries.mapIndexed { index, (step, usesOfIt) ->
        val start = System.nanoTime()
        val read = pool.submit<String> {
            StepImport.read(step).joinToString("; ") { solid ->
                val left = solid.findings.filter { "is not read" in it.message }
                val first = solid.findings.firstOrNull()?.message?.take(FINDING_SHOWN)?.replace('|', '/').orEmpty()
                "${solid.body.faces.size} faces read, ${left.size} left out, checked to ${"%.2g".format(solid.accuracy)} mm, " +
                    "colour ${solid.colour?.hex ?: "none"}, ${solid.faceColours.size} faces coloured, " +
                    "${solid.findings.size} findings $first"
            }
        }
        val said = try {
            read.get(limitSeconds, TimeUnit.SECONDS)
        } catch (expected: TimeoutException) {
            abandoned++
            "over $limitSeconds s, left running"
        } catch (failed: ExecutionException) {
            "failed: ${failed.cause?.let { "${it::class.simpleName}: ${it.message}" }?.take(FINDING_SHOWN)?.replace('|', '/')}"
        }
        val millis = (System.nanoTime() - start) / NANOS
        System.err.println("solid ${index + 1}/${solids.size} ${usesOfIt.first().name}: ${"%.0f".format(millis)} ms, $said")
        "| ${usesOfIt.first().name.replace('|', '/')} | ${usesOfIt.size} | ${"%.0f".format(millis)} | $said |"
    }
    return buildString {
        appendLine("# $title")
        appendLine()
        val megabytes = text.length / BYTES_PER_MB
        appendLine("$megabytes MB; parse ${"%.0f".format(parse.medianMillis)} ms; split ${"%.0f".format(split.medianMillis)} ms;")
        val over = if (abandoned > 0) "; $abandoned solids over the limit kept running" else ""
        appendLine("${solids.size} solids, ${uses.size} uses$over.")
        appendLine()
        appendLine("| Solid | Uses | Read ms | Result |")
        appendLine("|---|---:|---:|---|")
        rows.forEach(::appendLine)
    }
}

/** The report the arguments ask for of one STEP file, read or meshed solid by solid; null where they ask for neither. */
internal fun stepReportFor(args: Array<String>): String? = when (args.getOrNull(1)) {
    "step" -> stepReport(args[2], args.getOrNull(3)?.toLong() ?: DEFAULT_STEP_LIMIT)
    "stepMesh" -> {
        val only = args.getOrNull(ONLY).orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet()
        val report = if (args.getOrNull(ONLY + 1) == "faces") ::stepFaceReport else ::stepMeshReport
        report(args[2], args[3].toLong(), args[CHORD].toDouble(), only)
    }
    else -> null
}

private const val DEFAULT_STEP_LIMIT = 120L
private const val CHORD = 4
private const val ONLY = 5

/**
 * Meshing each distinct solid of one STEP file timed, within [chord] millimetres: the triangles it took, or why it
 * failed. [only], if not empty, names the solids to mesh by their place in the file, from 1. A solid that takes longer
 * than [limitSeconds] is named and left running in the background.
 */
internal fun stepMeshReport(path: String, limitSeconds: Long, chord: Double, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.map { (index, entry) ->
        val solids = StepImport.read(entry.key)
        val start = System.nanoTime()
        val meshed = pool.submit<String> {
            solids.joinToString("; ") { solid ->
                when (val mesh = Tessellator(chord).mesh(solid.body)) {
                    is Outcome.Done -> "${solid.body.faces.size} faces, ${mesh.value.faces.sumOf { it.triangles.size / CORNERS }} triangles"
                    is Outcome.Failed -> "failed: ${mesh.failure.message}"
                }
            }
        }
        val said = try {
            meshed.get(limitSeconds, TimeUnit.SECONDS)
        } catch (expected: TimeoutException) {
            "over $limitSeconds s, left running"
        } catch (failed: ExecutionException) {
            "threw ${failed.cause?.let { "${it::class.simpleName}: ${it.message}" }?.take(FINDING_SHOWN)}"
        }
        val millis = (System.nanoTime() - start) / NANOS
        val row = "| ${index + 1} | ${entry.value.first().name.replace('|', '/')} | ${"%.0f".format(millis)} | ${said.replace('|', '/')} |"
        row.also(System.err::println)
    }
    return (
        listOf(
            "| Solid | Name | Mesh ms | Result |",
            "|---:|---|---:|---|",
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

private const val MANY_TRIANGLES = 5000
private const val SLOW_FACE = 300.0
private const val CORNERS = 3
private const val NANOS = 1e6
private const val BYTES_PER_MB = 1_000_000
private const val FINDING_SHOWN = 200
