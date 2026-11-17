package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * The curves of each of [this] face's boundaries, counted by kind, and in how many runs a boundary lies where its
 * edges do not all follow on from one another: each run ends at a vertex the next does not start from.
 */
private fun Face.boundaries(): String = loops.joinToString(" / ") { loop ->
    val runs = loop.coedges.indices.count { loop.coedges[it].endVertex !== loop.coedges[(it + 1) % loop.coedges.size].startVertex }
    loop.coedges.groupingBy { it.edge.curve::class.simpleName.orEmpty() }.eachCount().entries.sortedBy { it.key }
        .joinToString(", ") { "${it.value} ${it.key}" } + if (runs > 0) " in $runs runs" else ""
}

/** What kind of B-spline face [this] is: its surface's degrees and how it closes, and the curves of its boundaries. */
internal fun Face.kind(): String? = (surface as? BSplineSurface)?.let { surface ->
    val closedV = surface.net.all { it.first().distanceTo(it.last()) <= CLOSES }
    val ways = listOfNotNull("u".takeIf { surface.periodU != null }, "v".takeIf { closedV })
    val closes = ways.joinToString(" and ").ifEmpty { "neither way" }
    val rational = if (surface.weights != null) "rational" else "polynomial"
    val seams = loops.sumOf { loop -> loop.coedges.count { coedge -> loop.coedges.count { it.edge === coedge.edge } > 1 } } / 2
    "${surface.degreeU} by ${surface.degreeV} $rational, closed $closes, $seams seams; ${boundaries()}"
}

/** What curve [this] edge runs along: a B-spline's degree, pieces and span, and any curve's kind. */
private fun Edge.kind(): String = (curve as? BSplineCurve)?.let { curve ->
    val rational = if (curve.weights != null) "rational" else "polynomial"
    "BSplineCurve [degree ${curve.degree} $rational, ${curve.knots.distinct().size - 1} pieces, %.6g..%.6g of %.6g..%.6g]"
        .format(start, end, curve.from, curve.to)
} ?: (curve as? IntersectionCurve)?.let { "IntersectionCurve [${it.knots.size} knots, %.6g..%.6g]".format(start, end) }
    ?: curve::class.simpleName.orEmpty()

/**
 * Where the edges of [face] meet the surface of [other], as a cut looks for the points to split them at: each one's
 * curve, the point, where that lies in [other], and how far the point lies off the face's own surface.
 */
private fun meetings(face: Face, other: Face, tolerance: Tolerance): String {
    val found = face.edges.flatMap { edge ->
        val contact = curveSurfaceContact(edge.curve, edge.start, edge.end, other.surface, tolerance)
        if (contact.liesOnSurface) return@flatMap listOf("${edge.kind()} along it")
        contact.parameters.map { t ->
            val p = edge.curve.point(t)
            "${edge.kind()} at %.6g, (%.4f, %.4f, %.4f), ${other.locate(p, tolerance)} of it, %.2g mm off its own face's surface"
                .format(t, p.x, p.y, p.z, face.surface.signedDistance(p))
        }
    }
    val said = found.take(LISTED).joinToString().ifEmpty { "no point" }
    return "the ${face.edges.size} edges of ${face.name.value} meet the surface of ${other.name.value} at ${found.size} points: $said"
}

/**
 * Where the edges of [face] cross its surface's line of constant u through [p], which says whether [p] lies in the face:
 * each one's curve and boundary, and the v it crosses at, read between two of a few points along it.
 */
private fun crossingsThrough(face: Face, p: Vec3): String {
    val at = face.surface.parameters(p)
    val period = face.surface.periodU
    val off = { u: Double -> (u - at.x).let { by -> period?.let { by - it * Math.rint(by / it) } ?: by } }
    val found = face.loops.flatMapIndexed { index, loop ->
        loop.coedges.flatMap { coedge ->
            coedge.edge.samples(SCAN_STEPS).map(face.surface::parameters).zipWithNext()
                .filter { (a, b) -> off(a.x) * off(b.x) <= 0.0 && abs(off(a.x) - off(b.x)) < (period ?: Double.MAX_VALUE) / SCAN_TURN }
                .map { (a, b) -> "${coedge.edge.kind()} of boundary ${index + 1} at v %.6g".format((a.y + b.y) / 2) }
        }
    }
    val said = found.take(LISTED).joinToString().ifEmpty { "nothing" }
    return "its line of constant u through there, at v %.6g, is crossed ${found.size} times: $said".format(at.y)
}

/**
 * How the boundaries of [face] run: each edge in turn from the vertex it leaves to the one it reaches, the vertices
 * lettered as they are met, with the parameters of the face's surface a little in from each end and how many times the
 * faces of [body] use the edge. A boundary that passes twice through one vertex, or an edge used once, shows here.
 */
private fun chain(face: Face, body: Body): String {
    val letters = HashMap<Vertex, String>()
    val letter = { vertex: Vertex -> letters.getOrPut(vertex) { "v${letters.size + 1}" } }
    val near = { coedge: Coedge, share: Double ->
        val t = coedge.startParameter + (coedge.endParameter - coedge.startParameter) * share
        face.surface.parameters(coedge.edge.curve.point(t)).let { "(%.4f, %.4f)".format(it.x, it.y) }
    }
    return face.loops.withIndex().joinToString("; ") { (index, loop) ->
        val run = loop.coedges.take(CHAINED).joinToString(", ") { coedge ->
            val uses = body.faces.sumOf { other -> other.loops.sumOf { it.coedges.count { used -> used.edge === coedge.edge } } }
            "${letter(coedge.startVertex)} to ${letter(coedge.endVertex)} ${near(coedge, INSET)}..${near(coedge, 1 - INSET)} used $uses"
        }
        "boundary ${index + 1} of ${loop.coedges.size}: $run"
    }
}

/**
 * The share of its B-spline surface's parameters [this] face reaches over, read from a few points of each edge: one
 * for a face that is the whole of its surface, less for a piece cut out of a larger one.
 */
private fun Face.covers(): Double? = (surface as? BSplineSurface)?.let { surface ->
    val at = edges.flatMap { it.samples(COVER_STEPS) }.map(surface::parameters)
    (if (surface.periodU != null) 1.0 else share(at.map { it.x }, surface.spanU)) * share(at.map { it.y }, surface.spanV)
}

/** How much of [span] the values [along] it reach over. */
private fun share(along: List<Double>, span: ClosedFloatingPointRange<Double>): Double =
    (along.max() - along.min()) / (span.endInclusive - span.start)

/** A box over all of [body] up to [share] of its way along [axis], a millimetre clear of it elsewhere. */
internal fun halfOver(body: Body, axis: Vec3, share: Double): Body {
    val clear = Vec3(CLEAR, CLEAR, CLEAR)
    val size = body.bounds.max - body.bounds.min
    val kept = (size dot axis) * share + CLEAR
    val box = size + clear * 2.0 - axis * ((size dot axis) + 2 * CLEAR - kept)
    return Solids.box(box, "half", Frame(body.bounds.min - clear, Vec3.X, Vec3.Y)).orThrow()
}

/** How [face] lies at [p]: its kind, the parameters of its surface's nearest point, how near those are to a knot, and how far off it is. */
private fun lying(face: Face, p: Vec3): String {
    val uv = face.surface.parameters(p)
    val knots = (face.surface as? BSplineSurface)?.let { surface ->
        val (toU, toV) = surface.knotsU.minOf { abs(it - uv.x) } to surface.knotsV.minOf { abs(it - uv.y) }
        ", u ${surface.spanU} v ${surface.spanV}, %.2g and %.2g from a knot".format(toU, toV)
    }.orEmpty()
    val kind = face.kind() ?: "${face.surface::class.simpleName}; ${face.boundaries()}"
    return "${face.name.value} [$kind] at (%.6g, %.6g)$knots, %.2g mm off".format(uv.x, uv.y, face.surface.signedDistance(p))
}

/** The faces of [body] that hold [p] or border on it, as nearly as twice the accuracy the solid is cut at: each one's kind and how far its surface passes. */
private fun facesAt(body: Body, p: Vec3): String {
    val reach = Tolerance.DEFAULT.over(body).linear * 2
    return body.faces
        .filter { it.bounds.contains(p, reach) && abs(it.surface.signedDistance(p)) <= reach }
        .filter { it.locate(p, Tolerance.DEFAULT.copy(linear = reach)) != Containment.OUTSIDE }
        .joinToString("; ") {
            "${it.name.value} [${it.kind() ?: it.surface::class.simpleName}] %.2g mm off".format(it.surface.signedDistance(p))
        }
}

/**
 * Where a Boolean of [body] and [half] failed: the kind of failure, its first places, how the first two faces it names
 * lie at the first, what crosses the first one's line through it, where its edges meet the second one's surface, and
 * which faces of the solid meet there.
 */
private fun whereOf(failure: Failure, body: Body, half: Body): String {
    val faces = failure.faces.mapNotNull { body.faceNamed(it) ?: half.faceNamed(it) }.distinct().take(2)
    val places = failure.at.take(PLACES)
    val first = places.firstOrNull() ?: return "${failure.kind}"
    val crossing = faces.takeIf {
        it.size == 2
    }?.let { (a, b) -> ", crossing sine %.3g".format((a.normalAt(first) cross b.normalAt(first)).length) }
    val at = places.joinToString { "(%.4f, %.4f, %.4f)".format(it.x, it.y, it.z) }
    val scanned = faces.firstOrNull()?.let { "; ${crossingsThrough(it, first)}; ${chain(it, body)}" }.orEmpty()
    val met = faces.takeIf { it.size == 2 }?.let { (a, b) -> "; ${meetings(a, b, Tolerance.DEFAULT.over(body, half))}" }.orEmpty()
    val lie = faces.joinToString("; ") { lying(it, first) }
    return "${failure.kind} at $at: $lie${crossing.orEmpty()}$scanned$met; there: ${facesAt(body, first)}"
}

/** The volume of the solid a Boolean of [body] and [half] [made], checked at the resolution it was [worked] at, or what is wrong with it. */
private fun volumeOf(made: Outcome<Body>, worked: Tolerance, body: Body, half: Body, work: Spent): Pair<Double?, String> = when (made) {
    is Outcome.Failed -> {
        val where = runCatching {
            whereOf(made.failure, body, half)
        }.getOrElse { "${made.failure.kind}, its place not read: ${it.message}" }
        null to "failed [$where]: ${made.failure.message} (faces ${made.failure.faces.joinToString { it.value }})"
    }
    is Outcome.Done -> {
        // What the solid itself has wrong, as a wall a file runs through another, is not the cut's.
        val findings = work.counted("checking") { BodyCheck.findingsSince(made.value, listOf(body, half), worked) }
        if (findings.isEmpty()) {
            measuredVolume(made.value, work) to "valid"
        } else {
            null to "${findings.size} findings: ${findings.first().message}"
        }
    }
}

/**
 * Where [thread] is in the kernel, looked at [LOOKS] times a little apart: the innermost of its own calls each time,
 * and the outermost, which say what the work is for.
 */
private fun whereIs(thread: Thread?): String = (0 until LOOKS).joinToString(" / ") {
    Thread.sleep(LOOK_APART_MS)
    val calls = thread?.stackTrace.orEmpty().filter { it.className.startsWith("dittocad.kernel") }
        .map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
    val outer = calls.drop(INNER_CALLS).takeLast(OUTER_CALLS)
    (calls.take(INNER_CALLS) + outer.takeIf { it.isNotEmpty() }?.let { listOf("…") + it }.orEmpty()).joinToString(" < ")
}

/** Where in the kernel [thrown] was thrown: the innermost of its calls there. */
private fun thrownIn(thrown: Throwable): String = thrown.stackTrace.filter { it.className.startsWith("dittocad.kernel") }.take(THROWN_CALLS)
    .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }

/** What [work] says, cut to [SHOWN] letters, or where it is in the kernel once it has run [limitSeconds]: it is left running in the background. */
internal fun bounded(pool: ExecutorService, limitSeconds: Long, work: () -> String?): String? {
    val worker = AtomicReference<Thread>()
    val working = pool.submit<String?> {
        worker.set(Thread.currentThread())
        work()
    }
    return try {
        working.get(limitSeconds, TimeUnit.SECONDS)
    } catch (expected: TimeoutException) {
        "over $limitSeconds s, left running in ${whereIs(worker.get())}"
    } catch (failed: ExecutionException) {
        "threw ${failed.cause?.let { "${it::class.simpleName}: ${it.message} in ${thrownIn(it)}" }}"
    }?.take(SHOWN)?.replace('|', '/')
}

/**
 * The volume of [made]. Where measuring it evaluates one B-spline surface [HEAVY] times or more, [work] is told the
 * faces on the surface evaluated most: each one's kind, its edges' curves and how its boundaries run.
 */
private fun measuredVolume(made: Body, work: Spent): Double {
    val before = made.faces.map { it.surface }.filterIsInstance<BSplineSurface>().distinct().map { it to it.evaluations }
    val volume = work.counted("measuring") { MassProperties.of(made).volume }
    val (most, asked) = before.map { (surface, was) -> surface to surface.evaluations - was }.maxByOrNull { it.second } ?: return volume
    if (asked >= HEAVY) {
        val faces = made.faces.filter { it.surface === most }.take(LISTED).joinToString(" and ") { face ->
            "${face.name.value} [${face.kind()}] with ${face.edges.take(LISTED).joinToString { it.kind() }}; ${chain(face, made)}"
        }
        work.note("measuring asked $asked of the surface of $faces")
    }
    return volume
}

/**
 * How cutting [body] in two by a box to [share] of its way along [axis] went: nothing said where both parts are sound,
 * each holds some of it, and they sum to it, as nearly as its own edges lie on its faces all over it.
 */
private fun cut(body: Body, axis: Vec3, share: Double, work: Spent): String? {
    val half = halfOver(body, axis, share)
    // A part is checked no finer than the solid's own edges lie on its faces: a corner the cut makes on such an edge lies that far off.
    val checked = Tolerance.DEFAULT.over(body, half).let { it.copy(linear = maxOf(it.linear, body.fit * OWN_FIT)) }
    val (inside, saidInside) = volumeOf(work.counted("cutting") { Booleans.intersect(body, half) }, checked, body, half, work)
    val (outside, saidOutside) = volumeOf(work.counted("cutting") { Booleans.subtract(body, half) }, checked, body, half, work)
    val whole = body.properties
    val over = (inside ?: 0.0) + (outside ?: 0.0) - whole.volume
    val allowed = maxOf(SUMS * abs(whole.volume), body.fit * whole.area)
    return when {
        inside == null -> "the part inside $saidInside"
        outside == null -> "the part outside $saidOutside"
        minOf(inside, outside) <= 0.0 -> "the solid was not cut: $inside mm³ of it inside and $outside outside"
        abs(over) > allowed -> "the parts are $over mm³ more than the whole of ${whole.volume}"
        else -> null
    }
}

/**
 * The evaluations of [body]'s B-spline surfaces a row's work takes, summed by what each was for: one row's, counted on
 * the thread that does the work and read once that is over.
 */
private class Spent(private val body: Body) {
    private val parts = ConcurrentHashMap<String, Long>()

    fun <T> counted(what: String, work: () -> T): T {
        val before = evaluations(body).first
        return work().also { parts.merge(what, evaluations(body).first - before, Long::plus) }
    }

    private val notes = ConcurrentLinkedQueue<String>()

    /** Adds [text] to what is said of the work. */
    fun note(text: String) {
        notes += text
    }

    /** The [whole] count, after it each part where the work had more than one, and what was noted of it. */
    fun said(whole: Long): String {
        val split = parts.entries.sortedBy { it.key }.takeIf { it.size > 1 }?.joinToString(prefix = ": ") { "${it.key} ${it.value}" }
        return "$whole${split.orEmpty()}" + notes.joinToString("") { "; $it" }
    }
}

/** How often the B-spline surfaces and curves of [body] have been evaluated so far. */
internal fun evaluations(body: Body): Pair<Long, Long> =
    body.faces.map { it.surface }.distinct().sumOf { (it as? BSplineSurface)?.evaluations ?: 0L } to
        body.edges.map { it.curve }.distinct().sumOf { (it as? BSplineCurve)?.evaluations ?: 0L }

/** What measuring [body] whole takes: its volume and area, and how often its B-spline surfaces and curves are evaluated for them. */
private fun measured(body: Body): String {
    val (surfacesBefore, curvesBefore) = evaluations(body)
    val whole = body.properties
    val (surfaces, curves) = evaluations(body)
    return "%.6g mm³ and %.6g mm² in %d evaluations of its B-spline surfaces and %d of its curves, over %d faces"
        .format(whole.volume, whole.area, surfaces - surfacesBefore, curves - curvesBefore, body.faces.size)
}

/**
 * The B-spline faces of one STEP file counted by kind, with how much of their surfaces they cover, and each solid that has one cut in two by a box, three ways:
 * to [SHARE] of its way along each axis. Both parts of each cut must be sound solids, each holding some of the whole,
 * whose volumes sum to its. A cut that fails says where: the faces it names, how they lie there, at what angle they
 * cross, and which faces of the solid meet there. Each solid is given
 * with how far its edges lie off its faces, the accuracy it is cut at, and first with what measuring it whole takes.
 * Each row counts how often the solid's B-spline surfaces were evaluated for it, the work whatever else the machine did,
 * and a cut's row how many of those went to cutting, to checking the parts and to measuring them, with the faces a
 * part's measuring asked most of where that is much; a cut left running goes on counting into the rows after it.
 * [only], if not empty, names the solids to cut by their place in the file, from 1. A cut or a measuring that takes
 * longer than [limitSeconds] is named and left running in the background.
 */
internal fun stepCutReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val kinds = HashMap<String, MutableList<Int>>()
    val covered = HashMap<String, MutableList<Double>>()
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).filter { solid -> solid.body.faces.any { it.surface is BSplineSurface } }.flatMap { solid ->
            solid.body.faces.forEach { face ->
                val kind = face.kind() ?: return@forEach
                kinds.getOrPut(kind) { ArrayList() }.add(index + 1)
                face.covers()?.let { covered.getOrPut(kind) { ArrayList() }.add(it) }
            }
            val whole: Pair<String, (Spent) -> String?> = WHOLE to { measured(solid.body) }
            val cuts = listOf("x" to Vec3.X, "y" to Vec3.Y, "z" to Vec3.Z).map { (named, axis) ->
                named to { counts: Spent -> cut(solid.body, axis, SHARE, counts) }
            }
            (listOf(whole) + cuts).map { (named, work) ->
                val start = System.nanoTime()
                val before = evaluations(solid.body).first
                val counts = Spent(solid.body)
                val said = bounded(pool, limitSeconds) { work(counts) }
                val millis = (System.nanoTime() - start) / MILLION
                val asked = counts.said(evaluations(solid.body).first - before)
                val fit = "%.2g".format(solid.body.fit)
                val name = solid.name.replace('|', '/')
                val row = "| ${index + 1} | $name | $fit | $named | ${"%.0f".format(millis)} | $asked | ${said ?: "sound"} |"
                row.also(System.err::println)
            }
        }
    }
    val cuts = rows.filterNot { "| $WHOLE |" in it }
    return (
        listOf("| Faces | In solids | Least and middle share of the surface covered | Kind |", "|---:|---|---|---|") +
            kinds.entries.sortedByDescending { it.value.size }.map { (kind, solids) ->
                val shares = covered[kind].orEmpty().sorted()
                val share = shares.takeIf { it.isNotEmpty() }?.let { "%.2f, %.2f".format(it.first(), it[it.size / 2]) }.orEmpty()
                "| ${solids.size} | ${solids.distinct().take(SOLIDS_SHOWN).joinToString(", ")} | $share | $kind |"
            } +
            listOf("", "${cuts.count { it.endsWith("| sound |") }} of ${cuts.size} cuts sound.", "") +
            listOf(
                "| Solid | Name | Edges off faces, mm | Cut along | ms | Evaluations of its B-spline surfaces | Result |",
                "|---:|---|---:|---|---:|---:|---|",
            ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val CLOSES = 1e-7
private const val CLEAR = 1.0
internal const val SHARE = 0.637
private const val SUMS = 1e-6

/** How many times as far as a solid's edges lie off its faces a cut's parts are checked to, as the kernel works a loose solid. */
private const val OWN_FIT = 2.0
private const val WHOLE = "whole"
private const val SHOWN = 9600
private const val PLACES = 4
private const val COVER_STEPS = 8
private const val SCAN_STEPS = 64
private const val SCAN_TURN = 4
private const val LISTED = 6
private const val CHAINED = 8
private const val INSET = 0.02
private const val LOOKS = 4
private const val LOOK_APART_MS = 250L
private const val INNER_CALLS = 3
private const val OUTER_CALLS = 5
private const val THROWN_CALLS = 8
private const val SOLIDS_SHOWN = 8
private const val MILLION = 1e6
private const val HEAVY = 2_000_000L
