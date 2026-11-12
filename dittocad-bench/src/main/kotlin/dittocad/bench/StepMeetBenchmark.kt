package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** A B-spline's knots one way: its pieces, and how many of the knots between them are written as often as the [degree], where it may turn. */
private fun knotsSaid(degree: Int, knots: List<Double>): String {
    val between = knots.distinct().drop(1).dropLast(1)
    val turning = between.count { at -> knots.count { it == at } >= degree }
    return "%.6g..%.6g in ${between.size + 1} pieces, $turning of the ${between.size} knots between them written $degree times or more"
        .format(knots.first(), knots.last())
}

/** What [surface] is: a B-spline's degrees and its knots each way, any other surface's kind. */
private fun surfaceSaid(surface: Surface): String = (surface as? BSplineSurface)?.let {
    "BSplineSurface ${it.degreeU} by ${it.degreeV}, u ${knotsSaid(it.degreeU, it.knotsU)}, v ${knotsSaid(it.degreeV, it.knotsV)}"
} ?: surface::class.simpleName.orEmpty()

/** Where [p] lies on [face]: the parameters of its surface's nearest point, how far off the surface it is, and whether the face holds it. */
private fun placed(p: Vec3, face: Face, tolerance: Tolerance): String = face.surface.parameters(p).let { uv ->
    "(%.6f, %.6f) %.1e off, ${face.locate(p, tolerance)}".format(uv.x, uv.y, face.surface.signedDistance(p))
}

/** The points where the edges of [face] meet the surface of [other]. */
private fun rimPoints(face: Face, other: Face, tolerance: Tolerance): List<Vec3> = face.edges.flatMap { edge ->
    curveSurfaceContact(edge.curve, edge.start, edge.end, other.surface, tolerance).parameters.map(edge.curve::point)
}

/**
 * What is known of where two faces meet before their curves are read: the first [face], the points where an edge of
 * either meets the other's surface ([rims]), those where curves cross or a crease is met ([crossings]), and how
 * nearly a point lies on a curve.
 */
private class Met(val face: Face, val rims: List<Vec3>, val crossings: List<Vec3>, val tolerance: Tolerance) {
    /** Which of [points] lie on [curve], as shares of its [length] along it, and how near it passes the nearest that does not. */
    private fun onCurve(curve: Curve, length: Double, points: List<Vec3>): String {
        val passed = points.map { p -> curve.parameter(p).let { t -> t to curve.point(t).distanceTo(p) } }
        val on = passed.filter { it.second <= tolerance.linear }.map { "%.3f".format(it.first / length) }
        val missed = passed.filter { it.second > tolerance.linear }.minOfOrNull { it.second }?.let { ", next %.2g off".format(it) }
        return "${on.size}" + (if (on.isEmpty()) "" else on.joinToString(prefix = " at ")) + missed.orEmpty()
    }

    /**
     * One [curve] where the surfaces meet: the piece of a B-spline surface it was traced on, its length, where its two
     * ends and its middle lie on the first face, and which of the edges' points and of the crossings lie on it.
     */
    fun row(index: Int, curve: Curve): String {
        val traced = curve as? IntersectionCurve
        val length = traced?.knots?.lastOrNull()?.takeIf { curve.period == null } ?: curve.period ?: 1.0
        val piece = traced?.let { listOf(it.first, it.second) }.orEmpty().filterIsInstance<BSplineSurface>().joinToString(" and ") {
            "u %.6f..%.6f v %.6f..%.6f".format(it.spanU.start, it.spanU.endInclusive, it.spanV.start, it.spanV.endInclusive)
        }
        val at = listOf(0.0, length / 2, length).joinToString(" | ") { placed(curve.point(it), face, tolerance) }
        val kind = curve::class.simpleName + if (curve.period != null) " closed" else ""
        return "| ${index + 1} | $kind | $piece | %.6g | $at | ${onCurve(curve, length, rims)} | ${onCurve(curve, length, crossings)} |"
            .format(length)
    }
}

/** The box two faces share, grown as a cut grows it before it looks for their curves in it. */
private fun shared(a: Aabb, b: Aabb): Aabb {
    val low = Vec3(maxOf(a.min.x, b.min.x), maxOf(a.min.y, b.min.y), maxOf(a.min.z, b.min.z))
    val high = Vec3(minOf(a.max.x, b.max.x), minOf(a.max.y, b.max.y), minOf(a.max.z, b.max.z))
    val margin = ((high - low).length * SHARED_MARGIN + SHARED_FLOOR).let { Vec3(it, it, it) }
    return Aabb(low - margin, high + margin)
}

/** What the surfaces of [face] and [other] meet in within the box the faces share, curve by curve. */
private fun meetingSaid(face: Face, other: Face, tolerance: Tolerance): List<String> {
    val region = shared(face.bounds, other.bounds)
    val size = region.size
    val head = listOf(
        "${face.name.value}: ${surfaceSaid(face.surface)}; ${face.kind() ?: face.surface::class.simpleName}",
        "${other.name.value}: ${surfaceSaid(other.surface)}",
        "sought in a box %.4f by %.4f by %.4f mm, at %.2g mm".format(size.x, size.y, size.z, tolerance.linear),
    )
    val found = intersect(face.surface, other.surface, tolerance, region) as? SurfaceIntersection.Curves
        ?: return head + "their surfaces meet in no curves that are traced"
    val rims = rimPoints(face, other, tolerance) + rimPoints(other, face, tolerance)
    return head + listOf(
        "${found.curves.size} curves, ${found.touching.size} of them touching; ${rims.size} points where an edge of one meets the " +
            "other's surface; ${found.crossings.size} points where curves cross or a crease is met",
        "",
        "| Curve | Kind | Traced on | Length, mm | Its start on the first face | Its middle | Its end | Edge points on it | Crossing points on it |",
        "|---:|---|---|---:|---|---|---|---|---|",
    ) + Met(face, rims, found.crossings, tolerance).let { met -> found.curves.mapIndexed(met::row) }
}

/** What the first B-spline face a failed cut of [body] by [half] names and the first face of the other solid it names meet in, or that the cut went. */
private fun failedMeeting(body: Body, half: Body): List<String> = when (val made = Booleans.intersect(body, half)) {
    is Outcome.Done -> listOf("the cut is made")
    is Outcome.Failed -> {
        val faces = made.failure.faces.mapNotNull { body.faceNamed(it) ?: half.faceNamed(it) }.distinct()
        val ofHalf = { face: Face -> half.faces.any { it === face } }
        val pair = (faces.firstOrNull { it.surface is BSplineSurface } ?: faces.firstOrNull())?.let { first ->
            faces.firstOrNull { ofHalf(it) != ofHalf(first) }?.let { first to it }
        }
        pair?.let { (first, second) -> meetingSaid(first, second, Tolerance.DEFAULT.over(body, half)) }
            ?: listOf("the cut fails naming no two faces, one of each solid: ${made.failure.message.take(FAILURE_SHOWN)}")
    }
}

/**
 * For each solid of one STEP file that has a B-spline face, cut in two as [stepCutReport] cuts it along each axis:
 * where a cut fails, what the first B-spline face the failure names and the first face of the other solid it names
 * meet in. Each curve found where their surfaces meet is given with the piece of the surface it was traced on, its
 * length, where its ends and its middle lie on the first face, and which points lie on it of those where an edge of
 * either face meets the other's surface and of those where curves cross or a crease is met. [only], if not empty,
 * names the solids by their place in the file, from 1. A cut that takes longer than [limitSeconds] is named and left
 * running in the background.
 */
internal fun stepMeetReport(path: String, limitSeconds: Long, only: Set<Int>): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    return uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).filter { solid -> solid.body.faces.any { it.surface is BSplineSurface } }.flatMap { solid ->
            listOf("x" to Vec3.X, "y" to Vec3.Y, "z" to Vec3.Z).flatMap { (named, axis) ->
                val working = pool.submit<List<String>> { failedMeeting(solid.body, halfOver(solid.body, axis, SHARE)) }
                val said = try {
                    working.get(limitSeconds, TimeUnit.SECONDS)
                } catch (expected: TimeoutException) {
                    listOf("over $limitSeconds s, left running")
                } catch (failed: ExecutionException) {
                    listOf("threw ${failed.cause?.let { "${it::class.simpleName}: ${it.message}" }}")
                }
                (listOf("## Solid ${index + 1} along $named", "") + said + "").onEach(System.err::println)
            }
        }
    }.joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val SHARED_MARGIN = 0.01
private const val SHARED_FLOOR = 1e-3
private const val FAILURE_SHOWN = 400
