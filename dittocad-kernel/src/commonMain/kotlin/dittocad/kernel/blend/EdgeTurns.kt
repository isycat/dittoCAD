package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** How a chamfer's edge and those after it turn at their ends, read a [step] in from them. */
internal class EdgeTurns(private val ctx: CarriedChamferContext) {
    private val stepMin = 1e-6
    private val stepMax = 1e-3

    /** How far apart along a curve, [span] of its parameter long and run at [speed], to read it for the way it turns. */
    fun step(span: Double, speed: Double): Double = span * sqrt(ctx.fit.linear / max(span * speed, 1.0)).coerceIn(stepMin, stepMax)

    /**
     * The bend of [own] followed past [end] until it has parted from [next], the edge it runs on into there, or, where
     * that bends alike all its length, from the first of those after it that does not. Null where it never parts from them,
     * and for a straight edge picked alone.
     */
    fun leaving(own: Turning, next: Edge, end: Vertex): Bend? {
        val bend = Bend.onwards(own) ?: Bend.straightOn(own).takeIf { ctx.joints.isNotEmpty() } ?: return null
        var (edge, from, gone) = Triple(next, end, 0.0)
        while (gone * bend.tightness < PI) {
            val span = lengthOf(edge)
            Bend.leaving(own, bend.turned(gone), at(edge, from), ctx.size * 2, gone to span)?.let { return it }
            gone += span
            from = if (from === edge.startVertex) edge.endVertex else edge.startVertex
            edge = ctx.onwardFrom(edge, from) ?: return null
        }
        return null
    }

    private fun lengthOf(edge: Edge): Double = abs(edge.end - edge.start) * edge.curve.derivative((edge.start + edge.end) / 2).length

    private fun at(edge: Edge, end: Vertex): Turning =
        at(edge.curve, if (end === edge.startVertex) edge.start else edge.end, min(edge.start, edge.end), max(edge.start, edge.end))

    /** How [curve] turns at [end], an end of its span from [from] to [to]. */
    fun at(curve: Curve, end: Double, from: Double, to: Double): Turning {
        val inward = (if (end == from) 1.0 else -1.0) * step(to - from, curve.derivative((from + to) / 2).length)
        val along = curve.derivative(end)
        val changed = (curve.derivative(end + inward) - along) / inward
        val square = along dot along
        return Turning(curve.point(end), along, (changed - along * ((changed dot along) / square)) / square)
    }
}

/** Where a curve ends, which way it runs there, and its curvature there, towards the centre it turns about. */
internal class Turning(val at: Vec3, val along: Vec3, val curvature: Vec3)

/**
 * How a wedge is carried past the ends of its edge: round that end's of [bends], or without one with its section moved
 * straight on along the edge; with [ownWays] each corner of the section goes straight on the way it itself runs at the
 * end, so the chamfer's face goes on as it is, where its setbacks widen or narrow along the edge. Past an end with one of
 * [narrowing] it narrows as that has it.
 */
internal class PastEnds(
    val bends: Pair<Bend?, Bend?> = null to null,
    val ownWays: Boolean = false,
    val narrowing: Pair<NarrowingBeside?, NarrowingBeside?> = null to null,
    val under: (Triple<Vec3, Vec3, Vec3>) -> Triple<Vec3, Vec3, Vec3> = { it },
) {
    /** A section with its corners the way round the wedge is built, its first two changed over to [flip] it. */
    fun order(flip: Boolean): (Triple<Vec3, Vec3, Vec3>) -> Triple<Vec3, Vec3, Vec3> =
        { section -> under(section).let { if (flip) Triple(it.second, it.first, it.third) else it } }

    /** Those of [tangents], the edge's at its two ends, along which the section is moved straight on past them. */
    fun straight(tangents: Pair<Vec3, Vec3>): Pair<Vec3?, Vec3?> = tangents.first.takeIf { straightOn(bends.first, narrowing.first) } to
        tangents.second.takeIf { straightOn(bends.second, narrowing.second) }

    private fun straightOn(bend: Bend?, narrowed: NarrowingBeside?): Boolean = bend == null && narrowed == null && !ownWays
}

/** The circle a curve bends round at one of its ends, or the line it runs straight on along. */
internal class Bend private constructor(private val turning: Turning, parting: Double, next: Double) {
    val tightness = turning.curvature.length
    private val bends = tightness > 0.0
    private val along = turning.along.normalized()

    /**
     * How far on a wedge goes to have parted from the edge it runs on into; where that edge, [next] long, ends before
     * then, also that much further, as the one after it may bend the same way again.
     */
    val reaches: List<Double> = listOfNotNull(parting, (parting + next).takeIf { next < parting && it * tightness < PI })
    private val centre = if (bends) turning.at + turning.curvature / (tightness * tightness) else turning.at
    private val axis = if (bends) (turning.along cross turning.curvature).normalized() else along

    fun carried(p: Vec3, by: Double): Vec3 = if (bends) rotateAbout(p, by * tightness, centre) else p + along * by

    fun direction(p: Vec3): Vec3 = if (bends) (axis cross (p - centre)) * tightness else along

    /** How far on it has turned square to the way it started: an edge that goes straight on there has parted from it before. */
    val quarter: Double get() = PI / 2 / tightness

    /** How far on what stands [depth] out of the bend has come down to the line it started along. */
    fun sunkBy(depth: Double): Double = acos(1.0 / (1.0 + depth * tightness)) / tightness

    /** The curvature [by] further on round the bend. */
    fun turned(by: Double): Vec3 = rotateAbout(turning.curvature, by * tightness, Vec3.ZERO)

    private fun rotateAbout(p: Vec3, angle: Double, pivot: Vec3): Vec3 {
        val c = cos(angle)
        val s = sin(angle)
        val rx = p.x - pivot.x
        val ry = p.y - pivot.y
        val rz = p.z - pivot.z
        val alongAxis = (axis.x * rx + axis.y * ry + axis.z * rz) * (1.0 - c)
        val cx = axis.y * rz - axis.z * ry
        val cy = axis.z * rx - axis.x * rz
        val cz = axis.x * ry - axis.y * rx
        return Vec3(
            pivot.x + rx * c + cx * s + axis.x * alongAxis,
            pivot.y + ry * c + cy * s + axis.y * alongAxis,
            pivot.z + rz * c + cz * s + axis.z * alongAxis,
        )
    }

    companion object {
        /** The bend of [own] followed as far as asked; null where it runs straight. */
        fun onwards(own: Turning): Bend? = if (own.curvature.length > 0.0) Bend(own, 0.0, 0.0) else null

        /** The line [own] runs straight on along. */
        fun straightOn(own: Turning): Bend = Bend(own, 0.0, 0.0)

        /**
         * The bend of [own], parted where it lies [apart] from [next], an edge it comes to after [stretch]'s first
         * length, its curvature there [bent], by the difference of their curvatures; the second is how long that edge
         * is. Null where the two bend alike and never part.
         */
        fun leaving(own: Turning, bent: Vec3, next: Turning, apart: Double, stretch: Pair<Double, Double>): Bend? {
            val tightness = own.curvature.length
            val parting = stretch.first + sqrt(2 * apart / (bent - next.curvature).length)
            return if (parting.isFinite() && parting * tightness < PI) Bend(own, parting, stretch.second) else null
        }
    }
}

/**
 * The section so far past [end], whose own is [last]: each corner goes straight on as it moves along [curve] there, read
 * [inward] from it. Null where one goes back against the curve, which folds the wedge.
 */
internal fun waysOn(
    curve: Curve,
    last: Triple<Vec3, Vec3, Vec3>,
    end: Double,
    inward: Double,
    section: (Double) -> Triple<Vec3, Vec3, Vec3>?,
): ((Double) -> Triple<Vec3, Vec3, Vec3>)? {
    val next = section(end + inward) ?: return null
    val (a, b, c) = Triple(next.first - last.first, next.second - last.second, next.third - last.third).mapEach { it / inward }
    val travel = curve.derivative(end)
    if (listOf(a, b, c).any { it dot travel <= 0.0 }) return null
    return { by -> Triple(last.first + a * by, last.second + b * by, last.third + c * by) }
}
