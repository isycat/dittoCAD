package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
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

private const val NANOS = 1e6
private const val BYTES_PER_MB = 1_000_000
private const val FINDING_SHOWN = 200
