package dittocad.kernel.topology

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Scan
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.chords
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round

/**
 * Heights along [scan] where this loop's edges cross it, by the half-open rule: a crossing is a sign change of the
 * offset from the scan's plane, with a shared vertex judged once by its stored position, so a scan through a vertex or
 * along an edge counts exactly as one moved infinitesimally to its positive side.
 */
internal fun Edge.crossings(scan: Scan): List<Double> {
    val parameters = listOf(start) + withinSpan(curve.extremes(scan.normal)) + end
    val offsets = parameters.mapIndexed { index, t ->
        scan.offset(
            when (index) {
                0 -> startVertex.position
                parameters.lastIndex -> endVertex.position
                else -> curve.point(t)
            },
        )
    }
    return (0 until parameters.lastIndex)
        .filter { (offsets[it] <= 0.0) != (offsets[it + 1] <= 0.0) }
        .map { curve.point(rootOn(scan, parameters[it], parameters[it + 1])) }
        .filter(scan::accepts)
        .map(scan::height)
}

private fun Edge.rootOn(scan: Scan, from: Double, to: Double): Double = monotoneRoot({ t -> scan.offset(curve.point(t)) }, from, to)

/**
 * The face's box, given [rim], the box of its edges. A face on a plane, a cylinder, a cone or a ruled surface lies within
 * its edges' box, since a straight line of the surface through any of its points leaves it at its boundary both ways. A
 * face on a sphere or a torus can swell beyond its edges, to where the surface turns back along an axis: each such
 * point the face holds is added. Where a torus turns back along a whole circle, the circle crosses the face's edges,
 * which then hold its height, or lies in the face with every one of its points, so one point of it serves. A pipe's
 * face and a set-back corner's swell too, by how much is not worked out: theirs is their edges' box, and [extent] holds
 * them whole.
 */
internal fun Face.boxFrom(rim: Aabb): Aabb = when (val shape = surface) {
    is Plane, is Cylinder, is Cone, is Ruled, is Pipe, is SetbackPatch -> rim
    is Sphere -> swollen(rim, AXES.flatMap { listOf(shape.frame.origin + it * shape.radius, shape.frame.origin - it * shape.radius) })
    is Torus -> swollen(rim, AXES.flatMap(shape::turningPoints))
}

/**
 * A box holding the whole face: its bounds, or for a pipe's face those grown by its widest ball, and for a set-back
 * corner's its patch's own box.
 */
internal val Face.extent: Aabb
    get() = when (val shape = surface) {
        is Plane, is Cylinder, is Cone, is Ruled, is Sphere, is Torus -> bounds
        is Pipe -> {
            val widest = edges.flatMap { edge -> listOf(edge.start, edge.end, (edge.start + edge.end) / 2).map(edge.curve::point) }
                .maxOf { shape.radiusAt(shape.spine.parameter(it)) }
            Vec3(widest, widest, widest).let { swell -> Aabb(bounds.min - swell * 2.0, bounds.max + swell * 2.0) }
        }
        is SetbackPatch -> shape.box
    }

private val AXES = listOf(Vec3.X, Vec3.Y, Vec3.Z)

/** [rim] grown to hold each of [points] that lies outside it and on the face. */
private fun Face.swollen(rim: Aabb, points: List<Vec3>): Aabb =
    points.filter { !rim.contains(it) && locate(it, Tolerance.DEFAULT) != Containment.OUTSIDE }.fold(rim, Aabb::including)

/** Where the torus turns back along [axis]: its highest and lowest points along it and the two saddles between. */
private fun Torus.turningPoints(axis: Vec3): List<Vec3> {
    val along = axis dot frame.z
    val across = axis - frame.z * along
    val u = atan2(across dot frame.y, across dot frame.x)
    val v = atan2(along, across.length)
    return listOf(Vec2(u, v), Vec2(u, v + PI), Vec2(u + PI, PI - v), Vec2(u + PI, -v)).map(::point)
}

/** Whether [p], near this face's surface, lies inside the face, on its boundary or outside it. */
fun Face.locate(p: Vec3, tolerance: Tolerance): Containment {
    if (edges.any { it.bounds.contains(p, tolerance.linear) && it.distanceTo(p) <= tolerance.linear }) return Containment.BOUNDARY
    val uv = surface.parameters(p)
    // A set-back corner's face is its whole patch.
    (surface as? SetbackPatch)?.let { return if (it.inside(uv)) Containment.INSIDE else Containment.OUTSIDE }
    val scan = surface.scan(surface.scanLevel(uv))
    val height = scan.height(p)
    val above = edges.filterNot { scan.clears(it.bounds, tolerance.linear) }.sumOf { edge -> edge.crossings(scan).count { it > height } }
    return if (above % 2 == 1) Containment.INSIDE else Containment.OUTSIDE
}

/**
 * Points of the face's interior, the best separated from its boundary first: the middle of each chord a scan cuts
 * across the face, then its thirds, so a face whose middles all lie on one line still has points off it.
 */
internal fun Face.interiorPoints(): List<Vec3> {
    (surface as? SetbackPatch)?.let { return it.interior() }
    val (low, high) = scanRange()
    return LEVEL_ORDER.flatMap { fraction ->
        val scan = surface.scan(low + (high - low) * fraction)
        edges.flatMap { it.crossings(scan) }
            .sorted()
            .chunked(2)
            .filter { it.size == 2 && it[1] > it[0] }
            .flatMap { (from, to) ->
                CHORD_SHARES.map { share -> (to - from) * minOf(share, 1.0 - share) to scan.pointAt(from + (to - from) * share) }
            }
    }.sortedByDescending { it.first }.map { it.second }
}

/** Where along each chord interior points are taken: its middle, then its thirds. */
private val CHORD_SHARES = listOf(0.5, 1.0 / 3.0, 2.0 / 3.0)

private fun Face.scanRange(): Pair<Double, Double> {
    val polylines = loops.map { loop -> loop.parameterPolyline(surface) }
    val levels = polylines.flatMap { line -> line.map { surface.scanLevel(it) } }
    val low = levels.min()
    val high = levels.max()
    val period = surface.periodU ?: return low to high
    return if (high - low >= period) low to low + period else low to high
}

/** Scan levels as fractions of the face's extent, spread so that the first few already sample the whole range. */
private val LEVEL_ORDER = listOf(0.5, 0.25, 0.75, 0.125, 0.375, 0.625, 0.875, 0.0625, 0.3125, 0.6875, 0.9375)

/** The loop as points in surface parameters, with u running continuously where it is periodic. */
internal fun Loop.parameterPolyline(surface: Surface): List<Vec2> {
    val samples = coedges.flatMap { coedge ->
        val span = coedge.endParameter - coedge.startParameter
        val steps = coedge.edge.curve.polylineSteps(coedge.startParameter, coedge.endParameter)
        if (steps > MAX_POLYLINE_STEPS) {
            fail(
                FailureKind.LIMIT_EXCEEDED,
                "an edge along a ${coedge.edge.curve::class.simpleName} would be drawn in $steps pieces, more than $MAX_POLYLINE_STEPS",
                listOf(coedge.edge.midpoint),
            )
        }
        (0 until steps).map { surface.parameters(coedge.edge.curve.point(coedge.startParameter + span * it / steps)) }
    }
    val period = surface.periodU ?: return samples + samples.first()
    val closing = surface.parameters(coedges.first().startVertex.position)
    return (samples.drop(1) + closing).runningFold(samples.first()) { previous, uv ->
        Vec2(wrapped(uv.x, previous.x - period / 2.0, period), uv.y)
    }
}

private fun Curve.polylineSteps(from: Double, to: Double): Int = polylineSteps(to - from, from, to)

private fun Curve.polylineSteps(span: Double, from: Double, to: Double): Int = when (this) {
    is Line -> 1
    is Circle, is Ellipse, is TorusSection, is MitreSeam, is NormalFoot, is SectionAcross, is ConicalSpiral -> max(
        MIN_ARC_STEPS,
        ceil(abs(span) / (PI / ARC_STEPS_PER_HALF_TURN)).toInt(),
    )
    is IntersectionCurve -> max(MIN_ARC_STEPS, ceil(chords(from, to, ::arcSteps)).toInt())
    is TouchingBranch -> max(MIN_ARC_STEPS, ceil(chords(from, to, ::arcSteps)).toInt())
    is ContactCurve -> max(MIN_ARC_STEPS, ceil(abs(span) / (period ?: abs(span)) * CONTACT_STEPS_PER_TURN).toInt())
    is Parabola -> max(MIN_ARC_STEPS, ceil(abs(span) * PARABOLA_STEPS).toInt())
}

/** As many steps along [length] as an arc of its [curvature] takes at [ARC_STEPS_PER_HALF_TURN] a half turn. */
private fun arcSteps(length: Double, curvature: Double): Double = length * curvature * ARC_STEPS_PER_HALF_TURN / PI

private const val MIN_ARC_STEPS = 4
private const val ARC_STEPS_PER_HALF_TURN = 16
private const val CONTACT_STEPS_PER_TURN = 128
private const val PARABOLA_STEPS = 16

/** The most pieces one edge of a loop is drawn in to find the loop's shape in surface parameters. */
private const val MAX_POLYLINE_STEPS = 1 shl 14

/** The number of turns this loop makes around a periodic surface: zero for a loop that can shrink to a point. */
internal fun List<Vec2>.windings(period: Double?): Int = if (period == null) 0 else round((last().x - first().x) / period).toInt()

/** The signed area enclosed in parameter space, positive counterclockwise. */
internal fun List<Vec2>.signedArea(): Double = zipWithNext { a, b -> a cross b }.sum() / 2
