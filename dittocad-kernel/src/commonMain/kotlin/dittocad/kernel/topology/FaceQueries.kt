package dittocad.kernel.topology

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Scan
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round

/**
 * Heights along [scan] where this loop's edges cross it, by the half-open rule: a crossing is a sign change of the
 * offset from the scan's plane, with a shared vertex judged once by its stored position, so a scan through a vertex or
 * along an edge counts exactly as one moved infinitesimally to its positive side.
 */
internal fun Edge.crossings(scan: Scan): List<Double> {
    val breaks = withinSpan(curve.extremes(scan.normal))
    val parameters = listOf(start) + breaks + end
    val heights = ArrayList<Double>()
    for (index in 0 until parameters.size - 1) {
        val from = parameters[index]
        val to = parameters[index + 1]
        val fromOffset = scan.offset(if (index == 0) startVertex.position else curve.point(from))
        val toOffset = scan.offset(if (index == parameters.size - 2) endVertex.position else curve.point(to))
        if ((fromOffset <= 0.0) == (toOffset <= 0.0)) continue
        val hit = curve.point(rootOn(scan, from, to))
        if (scan.accepts(hit)) heights += scan.height(hit)
    }
    return heights
}

private fun Edge.rootOn(scan: Scan, from: Double, to: Double): Double =
    monotoneRoot({ t -> scan.offset(curve.point(t)) }, from, to)

/** Whether [p], near this face's surface, lies inside the face, on its boundary or outside it. */
fun Face.locate(p: Vec3, tolerance: Tolerance): Containment {
    if (edges.any { it.distanceTo(p) <= tolerance.linear }) return Containment.BOUNDARY
    val uv = surface.parameters(p)
    val scan = surface.scan(surface.scanLevel(uv))
    val height = scan.height(p)
    val above = edges.sumOf { edge -> edge.crossings(scan).count { it > height } }
    return if (above % 2 == 1) Containment.INSIDE else Containment.OUTSIDE
}

/** Points of the face's interior, the best separated from its boundary first. */
internal fun Face.interiorPoints(): List<Vec3> {
    val range = scanRange()
    val levels = List(SCAN_LEVELS) { index -> range.first + (range.second - range.first) * LEVEL_ORDER[index] }
    val candidates = ArrayList<Pair<Double, Vec3>>()
    for (level in levels) {
        val scan = surface.scan(level)
        val heights = edges.flatMap { it.crossings(scan) }.sorted()
        for (index in 0 until heights.size - 1 step 2) {
            val width = heights[index + 1] - heights[index]
            if (width > 0.0) candidates += width to scan.pointAt((heights[index] + heights[index + 1]) / 2)
        }
    }
    return candidates.sortedByDescending { it.first }.map { it.second }
}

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
private val SCAN_LEVELS = LEVEL_ORDER.size

/** The loop as points in surface parameters, with u running continuously where it is periodic. */
internal fun Loop.parameterPolyline(surface: Surface): List<Vec2> {
    val period = surface.periodU
    val points = ArrayList<Vec2>()
    for (coedge in coedges) {
        val steps = coedge.edge.curve.polylineSteps(coedge.endParameter - coedge.startParameter)
        for (index in 0 until steps) {
            val t = coedge.startParameter + (coedge.endParameter - coedge.startParameter) * index / steps
            val uv = surface.parameters(coedge.edge.curve.point(t))
            val previous = points.lastOrNull()
            points += if (period != null && previous != null) {
                Vec2(wrapped(uv.x, previous.x - period / 2.0, period), uv.y)
            } else {
                uv
            }
        }
    }
    val first = points.first()
    val closing = surface.parameters(coedges.first().startVertex.position)
    val last = points.last()
    points += if (period != null) Vec2(wrapped(closing.x, last.x - period / 2.0, period), closing.y) else first
    return points
}

private fun Curve.polylineSteps(span: Double): Int = when (this) {
    is Line -> 1
    is Circle, is Ellipse -> max(MIN_ARC_STEPS, ceil(abs(span) / (PI / ARC_STEPS_PER_HALF_TURN)).toInt())
}

private const val MIN_ARC_STEPS = 4
private const val ARC_STEPS_PER_HALF_TURN = 16

/** The number of turns this loop makes around a periodic surface: zero for a loop that can shrink to a point. */
internal fun List<Vec2>.windings(period: Double?): Int =
    if (period == null) 0 else round((last().x - first().x) / period).toInt()

/** The signed area enclosed in parameter space, positive counterclockwise. */
internal fun List<Vec2>.signedArea(): Double {
    var twice = 0.0
    for (index in 0 until size - 1) twice += this[index] cross this[index + 1]
    return twice / 2
}
