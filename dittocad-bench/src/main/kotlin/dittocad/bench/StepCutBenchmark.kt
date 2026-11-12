package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs

/** What kind of B-spline face [this] is: its surface's degrees and how it closes, and the curves of its boundaries. */
private fun Face.kind(): String? = (surface as? BSplineSurface)?.let { surface ->
    val closedV = surface.net.all { it.first().distanceTo(it.last()) <= CLOSES }
    val ways = listOfNotNull("u".takeIf { surface.periodU != null }, "v".takeIf { closedV })
    val closes = ways.joinToString(" and ").ifEmpty { "neither way" }
    val rational = if (surface.weights != null) "rational" else "polynomial"
    val bounds = loops.joinToString(" / ") { loop ->
        loop.coedges.groupingBy { it.edge.curve::class.simpleName.orEmpty() }.eachCount().entries.sortedBy { it.key }
            .joinToString(", ") { "${it.value} ${it.key}" }
    }
    val seams = loops.sumOf { loop -> loop.coedges.count { coedge -> loop.coedges.count { it.edge === coedge.edge } > 1 } } / 2
    "${surface.degreeU} by ${surface.degreeV} $rational, closed $closes, $seams seams; $bounds"
}

/** A box over all of [body] up to [share] of its way along [axis], a millimetre clear of it elsewhere. */
private fun halfOver(body: Body, axis: Vec3, share: Double): Body {
    val clear = Vec3(CLEAR, CLEAR, CLEAR)
    val size = body.bounds.max - body.bounds.min
    val kept = (size dot axis) * share + CLEAR
    val box = size + clear * 2.0 - axis * ((size dot axis) + 2 * CLEAR - kept)
    return Solids.box(box, "half", Frame(body.bounds.min - clear, Vec3.X, Vec3.Y)).orThrow()
}

/** The volume of the solid a Boolean [made], checked, or what is wrong with it. */
private fun volumeOf(made: Outcome<Body>): Pair<Double?, String> = when (made) {
    is Outcome.Failed -> null to "failed: ${made.failure.message} (faces ${made.failure.faces.joinToString { it.value }})"
    is Outcome.Done -> BodyCheck.findings(made.value).let { findings ->
        if (findings.isEmpty()) {
            MassProperties.of(made.value).volume to "valid"
        } else {
            null to "${findings.size} findings: ${findings.first().message}"
        }
    }
}

/** How cutting [body] in two by a box to [share] of its way along [axis] went: nothing said where both parts are sound and sum to it. */
private fun cut(body: Body, axis: Vec3, share: Double, pool: ExecutorService, limitSeconds: Long): String? {
    val cutting = pool.submit<String?> {
        val half = halfOver(body, axis, share)
        val (inside, saidInside) = volumeOf(Booleans.intersect(body, half))
        val (outside, saidOutside) = volumeOf(Booleans.subtract(body, half))
        val whole = MassProperties.of(body).volume
        when {
            inside == null -> "the part inside $saidInside"
            outside == null -> "the part outside $saidOutside"
            abs(
                inside + outside - whole,
            ) > SUMS * abs(whole) -> "the parts are ${inside + outside - whole} mm³ more than the whole of $whole"
            else -> null
        }
    }
    return try {
        cutting.get(limitSeconds, TimeUnit.SECONDS)
    } catch (expected: TimeoutException) {
        "over $limitSeconds s, left running"
    } catch (failed: ExecutionException) {
        "threw ${failed.cause?.let { "${it::class.simpleName}: ${it.message}" }}"
    }?.take(SHOWN)?.replace('|', '/')
}

/**
 * The B-spline faces of one STEP file counted by kind, and each solid that has one cut in two by a box, three ways:
 * to [SHARE] of its way along each axis. Both parts of each cut must be sound solids whose volumes sum to the whole's.
 * [only], if not empty, names the solids to cut by their place in the file, from 1. A cut that takes longer than
 * [limitSeconds] is named and left running in the background.
 */
internal fun stepCutReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val kinds = HashMap<String, MutableList<Int>>()
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).filter { solid -> solid.body.faces.any { it.surface is BSplineSurface } }.flatMap { solid ->
            solid.body.faces.mapNotNull { it.kind() }.forEach { kinds.getOrPut(it) { ArrayList() }.add(index + 1) }
            listOf("x" to Vec3.X, "y" to Vec3.Y, "z" to Vec3.Z).map { (named, axis) ->
                val start = System.nanoTime()
                val said = cut(solid.body, axis, SHARE, pool, limitSeconds)
                val millis = (System.nanoTime() - start) / MILLION
                val row = "| ${index + 1} | ${solid.name.replace('|', '/')} | $named | ${"%.0f".format(millis)} | ${said ?: "sound"} |"
                row.also(System.err::println)
            }
        }
    }
    return (
        listOf("| Faces | In solids | Kind |", "|---:|---|---|") +
            kinds.entries.sortedByDescending { it.value.size }.map { (kind, solids) ->
                "| ${solids.size} | ${solids.distinct().take(SOLIDS_SHOWN).joinToString(", ")} | $kind |"
            } +
            listOf("", "${rows.count { it.endsWith("| sound |") }} of ${rows.size} cuts sound.", "") +
            listOf("| Solid | Name | Cut along | ms | Result |", "|---:|---|---|---:|---|") + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val CLOSES = 1e-7
private const val CLEAR = 1.0
private const val SHARE = 0.637
private const val SUMS = 1e-6
private const val SHOWN = 400
private const val SOLIDS_SHOWN = 8
private const val MILLION = 1e6
