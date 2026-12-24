package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How a chamfer's edge and those after it turn at their ends, read a [step] in from them. */
internal class EdgeTurns(private val ctx: CarriedChamferContext) {
    private val stepMin = 1e-6
    private val stepMax = 1e-3

    /** How far apart along a curve, [span] of its parameter long and run at [speed], to read it for the way it turns. */
    fun step(span: Double, speed: Double): Double = span * sqrt(ctx.fit.linear / max(span * speed, 1.0)).coerceIn(stepMin, stepMax)

    /**
     * The bend of [own] followed past [end] until it has parted from [next], the edge it runs on into there, or, where
     * that bends alike all its length, from the first of those after it that does not. Null where it never parts from them.
     */
    fun leaving(own: Turning, next: Edge, end: Vertex): Bend? {
        val bend = Bend.onwards(own) ?: return null
        var (edge, from, gone) = Triple(next, end, 0.0)
        while (gone * bend.tightness < PI) {
            Bend.leaving(own, bend.turned(gone), at(edge, from), ctx.size * 2, gone to lengthOf(edge))?.let { return it }
            gone += lengthOf(edge)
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
 * end, so the chamfer's face goes on as it is, where its setbacks widen or narrow along the edge.
 */
internal class PastEnds(val bends: Pair<Bend?, Bend?> = null to null, val ownWays: Boolean = false) {
    /** Whether the section is moved straight on along the edge past the end of [bend]. */
    fun straightOn(bend: Bend?): Boolean = bend == null && !ownWays
}

/** The circle a curve bends round at one of its ends. */
internal class Bend private constructor(private val turning: Turning, parting: Double, next: Double) {
    val tightness = turning.curvature.length

    /**
     * How far on a wedge goes to have parted from the edge it runs on into; where that edge, [next] long, ends before
     * then, also that much further, as the one after it may bend the same way again.
     */
    val reaches: List<Double> = listOfNotNull(parting, (parting + next).takeIf { next < parting && it * tightness < PI })
    private val centre = turning.at + turning.curvature / (tightness * tightness)
    private val axis = (turning.along cross turning.curvature).normalized()

    fun carried(p: Vec3, by: Double): Vec3 = Transform.rotation(axis, by * tightness, centre).point(p)

    fun direction(p: Vec3): Vec3 = (axis cross (p - centre)) * tightness

    /** The curvature [by] further on round the bend. */
    fun turned(by: Double): Vec3 = Transform.rotation(axis, by * tightness, Vec3.ZERO).point(turning.curvature)

    companion object {
        /** The bend of [own] followed as far as asked; null where it runs straight. */
        fun onwards(own: Turning): Bend? = if (own.curvature.length > 0.0) Bend(own, 0.0, 0.0) else null

        /**
         * The bend of [own], parted where it lies [apart] from [next], an edge it comes to after [stretch]'s first
         * length, its curvature there [bent], by the difference of their curvatures; the second is how long that edge
         * is. Null where it runs straight, or the two bend alike and never part.
         */
        fun leaving(own: Turning, bent: Vec3, next: Turning, apart: Double, stretch: Pair<Double, Double>): Bend? {
            val tightness = own.curvature.length
            val parting = stretch.first + sqrt(2 * apart / (bent - next.curvature).length)
            return if (tightness > 0.0 && parting * tightness < PI) Bend(own, parting, stretch.second) else null
        }
    }
}
