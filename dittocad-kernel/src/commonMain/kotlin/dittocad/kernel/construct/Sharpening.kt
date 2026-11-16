package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/** One side of a strip: the [surface] that goes on past its [rail], [support]'s own or, where it [stands], a flat one touching it. */
internal class StripSide(val rail: Coedge, val support: Face, val surface: Surface, val stands: Boolean)

/**
 * One end of a strip: its [edge], the plane it lies [on], the corners it has on the [near] side and the [far], and
 * whether the face beside it [lies] on that plane, to take what closes the end, or give it up, as part of itself.
 */
internal class StripEnd(val edge: Coedge, val on: Plane, val near: Vertex, val far: Vertex, val lies: Boolean)

/** A strip's [near] and [far] sides as they go on to meet once it is gone, and the [corners] of the edge they meet in, at its [ends]. */
internal class Sharpened(val near: StripSide, val far: StripSide, val ends: List<StripEnd>, val corners: List<Vec3>)

/**
 * Where the faces either side of [strip] meet once it is gone: each side goes on on its own surface, or, where that
 * meets the other nowhere near, as the fillet's that a second fillet took the wall of, on the plane that touches the
 * strip along a straight rail. Nothing else of [body] may stand in the space between the strip and the edge they meet in.
 */
internal class Sharpening(private val body: Body, private val strip: Strip, private val tolerance: Tolerance) {
    private fun across(use: Coedge): Face? = body.facesOf.getValue(use.edge).firstOrNull { it !== strip.face }

    /** The sides as they meet, their own surfaces before a flat one in the place of either; null where they do not meet near the strip. */
    fun found(): Sharpened? {
        val supports = strip.rails.mapNotNull(::across).takeIf { it.distinct().size == strip.rails.size } ?: return null
        val ends = endsOf() ?: return null
        val (nears, fars) = strip.rails.zip(supports).map { (rail, support) -> sidesOf(rail, support) }
        return nears.firstNotNullOfOrNull { near ->
            fars.firstNotNullOfOrNull { far -> cornersOf(near, far, ends)?.let { Sharpened(near, far, ends, it) }?.takeIf(::clear) }
        }
    }

    private fun endsOf(): List<StripEnd>? {
        val (first, last) = strip.ends.map { flatOf(it.edge, tolerance) ?: return null }
        val lies = { end: Coedge, on: Plane -> across(end)?.surface?.coincidesWith(on, tolerance, end.edge.midpoint) == true }
        return listOf(
            StripEnd(strip.first, first, strip.first.startVertex, strip.first.endVertex, lies(strip.first, first)),
            StripEnd(strip.last, last, strip.last.endVertex, strip.last.startVertex, lies(strip.last, last)),
        )
    }

    /** What may go on past [rail]: [support]'s own surface, and past a straight rail of a face not flat, the plane touching it there. */
    private fun sidesOf(rail: Coedge, support: Face): List<StripSide> {
        val own = StripSide(rail, support, support.surface, false)
        val line = rail.edge.curve as? Line
        if (line == null || support.surface is Plane) return listOf(own)
        val along = line.direction.normalized()
        val out = strip.face.normalAt(rail.edge.midpoint)
        return listOf(own, StripSide(rail, support, Plane(Frame(rail.edge.midpoint, along, out cross along)), true))
    }

    /** Where [near], [far] and each end's plane meet, a corner for each of [ends]; null where that is not near it, or is on the strip. */
    private fun cornersOf(near: StripSide, far: StripSide, ends: List<StripEnd>): List<Vec3>? = ends.map { end ->
        val on = listOf(near.surface, far.surface, end.on)
        val (a, b) = end.near.position to end.far.position
        // From where the planes touching each side at the end's own corners meet the end's plane.
        val rows = listOf(near.surface.gradient(a), far.surface.gradient(b), end.on.frame.z)
        val start = leastSquares(rows, listOf(rows[0] dot a, rows[1] dot b, rows[2] dot end.on.frame.origin))
        val found = (0 until STEPS).fold(start) { q, _ -> q - leastSquares(on.map { it.gradient(q) }, on.map { it.signedDistance(q) }) }
        val close = found.isFinite && found.distanceTo(start) <= start.distanceTo((a + b) / 2.0) + a.distanceTo(b)
        val apart = listOf(a, b).all { found.distanceTo(it) > tolerance.linear }
        found.takeIf { close && apart && on.all { abs(it.signedDistance(found)) <= tolerance.linear } } ?: return null
    }.takeIf { (first, last) -> first.distanceTo(last) > tolerance.linear }

    /**
     * Whether nothing of the body but the strip stands in the space between the strip and where its sides [met]: no
     * edge passes a point that lies over the strip, between its ends, and within both sides.
     */
    private fun clear(met: Sharpened): Boolean {
        val marks = met.ends.map { it.edge.edge.midpoint } + met.corners
        val within = marks.reduce(Vec3::plus) / marks.size.toDouble()
        val round = strip.face.surface
        val walls = (met.ends.map { it.on } + met.near.surface + met.far.surface + round).map { it to it.signedDistance(within) }
        val margin = body.fit + tolerance.linear
        val inside = { p: Vec3 ->
            walls.all { (wall, side) -> wall.signedDistance(p) * (if (side > 0.0) 1.0 else -1.0) > margin } &&
                strip.face.locate(round.point(round.parameters(p)), tolerance) != Containment.OUTSIDE
        }
        return body.edges.filterNot { it in strip.face.edges }.none { edge -> edge.samples(SAMPLES).any(inside) }
    }

    private companion object {
        const val STEPS = 12

        /** How many stretches each edge of the body is sampled in, to tell whether it passes through the space the strip leaves. */
        const val SAMPLES = 4
    }
}
